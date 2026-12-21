# Mission de Claude Code

Lis intégralement CAHIER_DES_CHARGES.md dans ce dossier. Réalise maintenant le projet jusqu’à la livraison de la v1. Le livrable est un moteur fonctionnel, testé, documenté et publié sur un nouveau dépôt GitHub public. Ne t’arrête pas au plan, au squelette ou au premier jalon. Travaille en français avec moi. Utilise l’anglais pour les noms de code, les commits et le README principal. Ajoute un guide de démarrage en français.

## 1. Préparer le travail

- Inspecte le dossier, les instructions locales, git status, la racine Git éventuelle et les remotes. Préserve les modifications existantes. Si tu te trouves dans un projet sans rapport, isole le nouveau projet dans un répertoire dédié et copie uniquement les deux documents de mission. Ne publie jamais le contenu d’un ancien dépôt.
- Vérifie Java 21, Git, GitHub CLI, Docker et Docker Compose. Fournis Maven Wrapper. Vérifie gh auth status puis gh api user --jq .login sans afficher de jeton. Utilise le compte personnel authentifié. Respecte l’identité Git configurée et les règles d’attribution applicables.
- Si GitHub est inaccessible ou non connecté, avance localement avec Git, les tests disponibles et un backlog dans docs/backlog.md. Donne les commandes de reprise exactes pour ce qui manque. Ne prétends jamais avoir créé ou poussé un dépôt sans preuve.
- Initialise main dans le nouveau projet. Crée .gitignore avant le premier commit. Exclure secrets, .env, clés, bases, dumps, logs, sorties Maven, configurations privées et données personnelles. Inspecte les fichiers suivis, l’historique à publier et les changements indexés. Ajoute explicitement les seuls chemins nécessaires. Conserve les deux documents dans le projet.
- Crée sur le compte personnel un nouveau dépôt public nommé java-order-matching-engine. En cas de collision vérifiée, utilise un suffixe libre tel que -v1 ou -2. Ne réutilise pas un dépôt inconnu, ne change pas sa visibilité et ne remplace aucun remote existant. Pour un nouveau dépôt local sans origin, après le premier commit vérifié, utilise la commande suivante en remplaçant les paramètres.

```bash
gh repo create LOGIN/NOM --public --source=. --remote=origin --push --description "Java 21 price-time priority matching engine with LMAX Disruptor and real-time WebSocket market data"
gh repo view LOGIN/NOM --json url,visibility,defaultBranchRef
```

Vérifie PUBLIC et main. Active les issues si nécessaire. Crée les six milestones et les issues du cahier des charges avec GitHub CLI ou son API. Vérifie les éléments existants avant chaque reprise pour éviter les doublons. Garde le serveur de démonstration local. Seul le code du nouveau projet est destiné à être public.

## 2. Maximiser les commits utiles chaque jour de travail

Découpe chaque issue en petites évolutions vérifiables avant de coder. Dès qu’une évolution cohérente est terminée, exécute ses tests ciblés, vérifie git diff --cached et git diff --cached --check, puis crée immédiatement son commit. Évite d’accumuler plusieurs fonctionnalités dans un seul commit de fin de journée. Il n’y a aucun plafond quotidien. Conserve chaque commit compréhensible isolément et compilable dès que le build existe.

Exemple de découpage pour le carnet, à adapter au travail réellement fait.

```text
feat(core): validate tick-aligned prices and lot quantities
feat(book): maintain ordered bid and ask levels
feat(book): preserve FIFO priority within each price level
feat(matching): execute crossing limit orders at maker price
feat(matching): retain priority after partial fills
feat(matching): sweep multiple price levels for market orders
feat(matching): expire unfilled market quantity
feat(book): cancel an open order through the order index
feat(matching): prevent self-trades by expiring the taker remainder
test(core): compare randomized sequences with a reference book
```

- Inclus les tests du comportement avec son implémentation. Des tests de charge, de concurrence ou de régression supplémentaires peuvent former des commits autonomes. Utilise Conventional Commits et référence les issues réelles dans le corps du commit.
- Aucun commit vide, antidaté, doublonné ou créé uniquement pour gonfler le compteur. Ne modifie pas l’horloge, les auteurs ou l’historique. Ne crée pas de robot qui produit des changements sans valeur.
- Après la fondation, utilise une branche courte par issue, par exemple feat/12-limit-orders. Pousse régulièrement les commits vérifiés, au minimum à la fin de chaque issue et de chaque session active si la publication est possible. Ne pousse jamais de secret ni de code étranger.
- Ouvre une pull request avec résumé, tests exécutés, preuves et Closes #N. Vérifie la CI, corrige les échecs puis fusionne avec un commit de merge pour conserver les commits individuels sur main lorsque les règles le permettent. Évite le squash. Respecte les protections et les revues obligatoires. Aucun force-push. Synchronise main avant l’issue suivante.
- À chaque reprise, lis le backlog, les issues, les PR, git status et git log. Reprends la première tâche inachevée. Ne crée pas de commits de suivi sans changement réel. Une session inactive ne produit aucun commit.

## 3. Exécution technique

Suis les jalons M1 à M6 du cahier des charges. Commence par rendre le scénario des quatre transactions exécutable dans le domaine Java pur. Vérifie les invariants avant d’ajouter le parallélisme. Isole ensuite les adaptateurs de persistance et de diffusion. Aucun mock permanent sur le chemin de démonstration.

Documente les choix structurants dans docs/architecture.md, y compris la frontière du commit SQL, les séquences, les règles de reprise et le coût des structures de données. En cas d’ambiguïté mineure, choisis la solution la plus simple compatible avec le cahier et consigne-la. Continue les autres travaux si une dépendance externe bloque une étape. Ne supprime jamais de données existantes pour réinitialiser une démo.

## 4. Vérification finale et compte rendu

Dans un clone temporaire propre, suis le README avec des données isolées. Lance la suite Maven, construis les images, démarre Compose, exécute la démonstration, vérifie le WebSocket et la reprise après redémarrage. Lance les benchmarks et publie les résultats reproductibles dans docs/performance.md. Vérifie les derniers contrôles CI, les commits intégrés sur main, la visibilité et l’URL distante.

Remets un bilan en français indiquant le lien GitHub vérifié, le dernier commit, les fonctionnalités livrées, les commandes de démarrage et de test, les résultats réels, les limites et les issues restantes. Compte les commits de travail intégrés par jour avec git log origin/main --no-merges --date=short --format=%ad en regroupant par date. Distingue les commits encore sur branche. Ne déclare pas la livraison complète si des critères restent non vérifiés.
