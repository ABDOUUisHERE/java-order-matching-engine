# Moteur de trading et d’appariement d’ordres haute performance

**Version 1.0 · Projet proposé pour GitHub · java-order-matching-engine**

## 1. Résultat attendu

Construire un moteur Java 21 qui reçoit des ordres concurrents, les traite dans un ordre déterministe et diffuse chaque changement du carnet en temps réel. Un développeur doit pouvoir cloner le dépôt public, lancer Docker Compose, passer deux ordres depuis deux comptes de démonstration et retrouver la transaction après redémarrage.

Le produit est un simulateur de marché en continu. Il ne se connecte à aucun courtier et ne déplace aucun fonds. Les instruments de démonstration ALPHA-USD et BETA-USD sont fictifs. Portefeuilles, marge, règlement, stratégies automatiques, modification d’ordre et déploiement public du serveur sont hors périmètre de la v1.

**Technologies imposées** — Java 21, Spring Boot, LMAX Disruptor, WebSocket, Redis, PostgreSQL et Docker. Choix complémentaires proposés pour la v1 — Maven Wrapper, Flyway, JDBC, JUnit 5, Testcontainers, JMH, Micrometer et GitHub Actions. Épingler des versions compatibles et documenter les choix.

## 2. Démonstration de référence

Depuis un carnet ALPHA-USD vide, soumettre ces commandes dans cet ordre et attendre la confirmation de chacune. Un prix de 100,00 USD correspond à 10 000 ticks. Les lettres désignent des ordres distincts.

| Étape | Commande | Exécutions attendues | Ventes restantes |
|---|---|---|---|
| 1 | Alice vend A, 5 lots à 100,00 | Aucune | A × 5 |
| 2 | Bob vend B, 4 lots à 100,00 | Aucune | A × 5 puis B × 4 |
| 3 | Alice vend C, 3 lots à 101,00 | Aucune | A × 5, B × 4, C × 3 |
| 4 | Chloé achète D, 7 lots limités à 101,00 | 5 avec A puis 2 avec B, tous à 100,00 | B × 2, C × 3 |
| 5 | Chloé achète E, 6 lots au marché | 2 avec B à 100,00 puis 3 avec C à 101,00 | Aucune |

À la fin, A, B, C et D sont FILLED. E est EXPIRED avec 5 lots exécutés et 1 expiré. Quatre transactions totalisent 12 lots. Aucun ordre ne reste ouvert. Rejouer la requête E avec la même clé ne produit aucune transaction supplémentaire. Le script de démonstration vérifie ces résultats et renvoie un code non nul en cas d’écart.

## 3. Contrat du moteur

- Maintenir un carnet indépendant par instrument. Classer les achats par prix décroissant et les ventes par prix croissant. Au même prix, appliquer FIFO selon la séquence d’admission du moteur. Ignorer l’heure fournie par le client.
- Un achat LIMIT peut consommer les ventes de prix inférieur ou égal à sa limite. Une vente LIMIT peut consommer les achats de prix supérieur ou égal. Chaque transaction prend le prix de l’ordre déjà présent, appelé maker. L’ordre entrant est le taker.
- Exécuter le minimum des deux quantités restantes. Continuer tant que le meilleur prix est compatible. Une exécution partielle du maker conserve son rang. Supprimer immédiatement les nœuds épuisés et les niveaux vides.
- LIMIT utilise GTC. Placer le reliquat en fin de file à son prix. MARKET utilise IOC, sans prix limite. Expirer tout reliquat, y compris la totalité si le carnet est vide. Aucun MARKET ne reste au carnet.
- Si le meilleur maker appartient au taker, expirer le reliquat entrant avec le motif SELF_TRADE_PREVENTED. Conserver les exécutions antérieures et le maker intact. Ne pas sauter le maker.
- Une annulation par le propriétaire retire uniquement le solde ouvert. Sérialiser annulations et exécutions dans le même flux. Le premier événement valide gagne. Une nouvelle annulation d’un ordre terminal échoue avec ORDER_NOT_OPEN.
- Statuts persistés des ordres admis — OPEN, PARTIALLY_FILLED, FILLED, CANCELLED, EXPIRED. Une commande refusée ne crée aucun ordre actif. Conserver le motif de fin et les quantités déjà exécutées.
- Prix et quantités en entiers long dans le cœur. Un tick vaut 0,01 USD et un lot vaut une unité. À l’entrée, convertir exactement les chaînes décimales avec BigDecimal. Refuser les fractions de tick, les valeurs nulles ou négatives et les dépassements. Borner les quantités et prix par configuration. Vérifier les additions agrégées. Aucun double ou float pour les montants.

Après chaque commande, vérifier en test que le meilleur achat est strictement inférieur à la meilleure vente quand les deux existent. Pour chaque ordre, quantité initiale = exécutée + ouverte + annulée + expirée. Le volume d’un niveau égale la somme des soldes de sa file. Chaque transaction débite les deux côtés de la même quantité.

## 4. Architecture et concurrence

Livrer une application Spring Boot unique et un module de domaine Java pur. Découper en modules Maven selon les responsabilités suivantes.

| Module | Responsabilité |
|---|---|
| matching-core | Commandes, résultats immuables, carnet, règles et invariants sans dépendance réseau |
| matching-runtime | Disruptor, routage par instrument, séquences, files bornées et arrêt ordonné |
| trading-app | REST, WebSocket, sécurité, PostgreSQL, Redis, observabilité et interface de démonstration |
| benchmarks | JMH et générateur de charge reproductible |

1. Les producteurs HTTP valident les entrées et publient dans un RingBuffer Disruptor multi-producteur de taille bornée, puissance de deux. Utiliser une publication non bloquante en saturation. Une commande refusée avant admission ne doit jamais s’exécuter.
2. Utiliser un consommateur écrivain unique par partition. Affecter chaque symbole à une seule partition stable pendant la session. Prévoir deux partitions configurables pour démontrer le parallélisme entre symboles. Interdire deux instances actives sur le même journal en v1.
3. Stocker les niveaux dans deux NavigableMap. Utiliser des files FIFO doublement chaînées et un index orderId vers nœud pour retirer un ordre sans parcourir la file. Documenter le coût de suppression du dernier ordre d’un niveau. Les lecteurs utilisent des vues immuables confirmées.
4. Garder le chemin d’appariement sans appel réseau, accès disque ou journalisation par transaction. Transmettre les résultats à un écrivain PostgreSQL via une file bornée. Ne jamais exposer un objet réutilisable du RingBuffer après consommation.
5. Séparer résultat calculé et résultat confirmé. Pour simplifier la v1, autoriser un lot en attente par partition et suspendre le traitement suivant jusqu’à confirmation du lot. La persistance peut limiter le débit global. Mesurer cet effet séparément.
6. À l’arrêt, fermer l’admission, vider les files dans un délai borné, confirmer les écritures et arrêter les consommateurs. En cas d’issue incertaine, reprendre à partir du journal durable.

## 5. Persistance et reprise

PostgreSQL est la source de vérité. Créer des migrations Flyway et les contraintes suivantes.

| Table | Données et contraintes principales |
|---|---|
| instruments | symbole unique, tick, lot, bornes, activation |
| commands | propriétaire, clé de requête, contenu normalisé, résultat, symbole et séquence. Unicité par propriétaire et clé, puis par symbole et séquence |
| orders | identifiant, propriétaire, symbole, côté, type, prix éventuel, quantités, statut, priorité, dates UTC |
| trades | identifiant unique, symbole, séquence, rang dans la commande, maker, taker, prix et quantité |
| outbox | identifiant d’événement unique, symbole, version, contenu et état de diffusion |

Écrire commande, résultat, ordres modifiés, transactions et événements dans la même transaction SQL. Indexer les recherches par propriétaire et date, ainsi que par symbole et séquence. Confirmer au client et rendre visible uniquement après commit. En cas d’échec SQL ou de commit incertain, arrêter la partition, écarter son état spéculatif et relire le journal avant réouverture. Ne jamais annoncer un succès anticipé.

Réserver les clés d’idempotence en cours de traitement avant le routage. Deux requêtes identiques simultanées partagent le résultat. Même clé et contenu différent donnent un conflit. Après redémarrage, consulter le résultat durable. En cas de délai dépassé après admission, indiquer que l’issue est inconnue et permettre la consultation par clé.

Reconstruire les carnets par séquence au démarrage en conservant les identifiants, priorités et horodatages initiaux. Le rejeu n’émet aucune nouvelle transaction ni notification métier. Vérifier la continuité du journal avant de passer en état prêt. Reprendre séparément les événements outbox en attente. Tester un arrêt brutal après commit et avant réponse.

Redis met en cache les instantanés publics versionnés. Empêcher une ancienne version d’écraser une plus récente. En cas d’indisponibilité, utiliser la vue confirmée locale et signaler le mode dégradé. Redémarrer avec un Redis vide doit fonctionner.

## 6. API et diffusion

Fournir une spécification OpenAPI et des exemples curl exécutables. Utiliser deux ou trois jetons de démonstration générés localement, associés à des propriétaires distincts. Déduire le propriétaire du jeton. Protéger les commandes et lectures privées. Le carnet et les transactions publiques sont anonymisés.

| Méthode et route sous /api/v1 | Contrat |
|---|---|
| GET /instruments | Instruments et contraintes |
| POST /orders | Créer un ordre et retourner son résultat confirmé, avec les transactions associées |
| DELETE /orders/{orderId} | Annuler le solde et retourner l’état confirmé |
| GET /orders/{orderId} | État privé et détail des quantités |
| GET /orders?symbol=ALPHA-USD&status=OPEN | Liste privée paginée avec curseur |
| GET /commands/{requestId} | Consulter le résultat de sa requête |
| GET /books/{symbol}?depth=20 | Meilleurs niveaux agrégés, profondeur de 1 à 100, version |
| GET /trades?symbol=ALPHA-USD&limit=50 | Dernières transactions publiques, maximum 100 |

Exiger Idempotency-Key sur POST et DELETE. Exemple de corps pour l’étape 4.

```json
{"symbol":"ALPHA-USD","side":"BUY","type":"LIMIT","price":"101.00","quantity":7}
```

Pour MARKET, omettre price. Réponse de création HTTP 201 avec orderId, requestId, sequence, status, filledQuantity, openQuantity, expiredQuantity, cancelledQuantity et trades. Restituer le résultat initial pour une répétition identique. Annulation réussie HTTP 200. Erreurs JSON avec code stable, message et requestId. Prévoir 400 pour format, 401 pour authentification, 404 pour ressource inconnue ou appartenant à autrui, 409 pour conflit, 422 pour règle métier, 429 pour saturation avant admission et 503 pour service indisponible ou résultat incertain avec code distinct.

WebSocket public sur /ws/market. Exemple de souscription et de premier message.

```json
{"op":"subscribe","symbol":"ALPHA-USD","depth":20}
{"type":"snapshot","symbol":"ALPHA-USD","version":3,"bids":[],"asks":[["100.00",9],["101.00",3]]}
```

Envoyer ensuite un message par version publique avec previousVersion, version, niveaux modifiés en quantités absolues et liste ordonnée des transactions. Un volume nul supprime le niveau. Inclure les entrées et sorties du top demandé. Assurer une transition sans perte entre instantané et flux. Ignorer les doublons, redemander un instantané sur rupture, gérer désabonnement et reconnexion. Borner les files par client et déconnecter les consommateurs trop lents sans bloquer le moteur.

## 7. Démonstration visuelle et exploitation

Servir une page HTML, CSS et JavaScript depuis Spring Boot. Afficher le symbole, le meilleur achat, la meilleure vente, l’écart, les niveaux avec barres de profondeur, les dernières transactions et la connexion WebSocket. Prévoir un formulaire LIMIT ou MARKET, un sélecteur de compte de démonstration local et une liste des ordres personnels avec annulation. Masquer le champ prix pour MARKET. Tester deux onglets et la reconnexion. Ne jamais intégrer les jetons dans les fichiers publiés.

Livrer un Dockerfile multiétape, un compose.yaml avec application, PostgreSQL et Redis, des contrôles de santé, un volume PostgreSQL, .env.example et un script de configuration locale. Exposer l’application sur localhost par défaut. Garder les bases sur le réseau interne. Fournir les commandes Bash et PowerShell pour démarrer, tester, rejouer la démonstration sur des données isolées et arrêter sans supprimer les volumes utilisateur.

Exposer santé, disponibilité, débit, latences, taux de rejet, occupation des files, retard de diffusion et clients WebSocket. Ne pas enregistrer les jetons ni les corps privés. Documenter les limites du mode démonstration.

## 8. Vérification et performances

| Test | Résultat exigé |
|---|---|
| Scénario de référence et scénario symétrique | Prix maker, FIFO et quantités exacts |
| Achat limité à 99,99 face à 100,00 | Aucune exécution, les deux ordres restent ouverts |
| MARKET sans contrepartie | EXPIRED, zéro transaction |
| Annulation en milieu de file et après exécution partielle | Solde retiré, rang des voisins inchangé |
| Auto-appariement après une première exécution | Premier échange conservé, reliquat expiré |
| 100 envois concurrents de la même clé | Un seul effet durable |
| Deux acheteurs concurrents pour un seul lot | Une seule vente, jamais de volume négatif |
| Annulation et exécution simultanées | Résultat conforme à l’ordre séquencé |
| Charge sur les deux instruments | Aucun mélange de carnets ou d’événements |
| Panne Redis, panne SQL, redémarrage et client lent | Comportements conformes aux sections 4 à 6 |
| Tests génératifs avec graine enregistrée | Comparaison après chaque commande avec un modèle séquentiel simple |

Exécuter les tests unitaires et les intégrations réelles PostgreSQL et Redis avec Testcontainers. Ajouter un test HTTP et WebSocket de bout en bout. La CI exécute ./mvnw -B verify et vérifie la construction Docker sur les pull requests et sur main.

**Cibles exploratoires du cœur en mémoire** — viser 100 000 commandes/s et une latence p99 inférieure à 100 µs sur le scénario mixte, à mesurer séparément. Ces valeurs sont des objectifs proposés. Publier les chiffres mesurés même si les objectifs ne sont pas atteints.

- JMH — au moins 2 forks, 5 phases de chauffe et 10 phases mesurées de 1 seconde. Précharger 100 niveaux de chaque côté. Tester ajout, annulation, exécution simple, balayage de 10 niveaux et mélange de 50 % LIMIT passifs, 30 % annulations valides et 20 % MARKET. Garder la profondeur contrôlée et documenter les réinitialisations hors mesure.
- Mesurer séparément le cœur, la traversée du Disruptor et le service complet avec persistance. Pour HTTP, utiliser une charge à débit imposé par paliers pendant 60 secondes après chauffe. Mesurer jusqu’à la réponse confirmée et, séparément, jusqu’à la réception WebSocket depuis le même client de test.
- Publier p50, p95, p99, p99,9, débit accepté et confirmé, erreurs, rejets, allocations et GC. Indiquer CPU, RAM, OS, JDK, options JVM, protocole, graine, date et commit. Conserver les résultats bruts. Si un test reste impossible, indiquer « non exécuté » et la cause.

## 9. Livraison par jalons

| Jalon | Issues à créer séparément | Critère de sortie |
|---|---|---|
| M1 Fondation | Maven et Java 21, CI, modèle métier, décisions d’architecture | Construction reproductible |
| M2 Carnet | Niveaux et FIFO, LIMIT, MARKET, annulation, prévention d’auto-appariement, tests génératifs | Scénario de référence validé |
| M3 Concurrence | Disruptor, partitions, saturation, arrêt ordonné | Tests concurrents reproductibles |
| M4 Durabilité | Flyway, journal, idempotence, reprise, outbox | Redémarrage sans doublon |
| M5 Accès | Authentification locale, REST, OpenAPI, Redis, WebSocket | Deux clients synchronisés |
| M6 Livraison | Page de démonstration, Docker Compose, script de démo, métriques, benchmarks, documentation | Installation vérifiée depuis un clone vierge |

Chaque issue décrit le résultat observable, les dépendances et les tests attendus. Relier les pull requests aux issues. Les jalons expriment un ordre de dépendance, sans imposer de calendrier artificiel.

La v1 est livrée lorsque les fonctions demandées sont démontrables, que les tests passent, que le dépôt public est vérifié et que le README contient installation, exemples, diagramme d’architecture, résultats réels, limites et procédure de reprise. Décrire les écarts restants dans le bilan. Le fichier CLAUDE.md définit les règles d’exécution.
