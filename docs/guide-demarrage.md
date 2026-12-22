# Guide de démarrage rapide

## Prérequis

- **Java 21** : vérifiez avec `java --version`
- **Docker et Docker Compose** : vérifiez avec `docker --version` et `docker compose version`
- **Git** : vérifiez avec `git --version`

## Démarrage avec Docker Compose

```bash
# Cloner le dépôt
git clone https://github.com/ABDOUUisHERE/java-order-matching-engine.git
cd java-order-matching-engine

# Construire l'application (l'image runtime reprend ce JAR)
./mvnw -B package -pl trading-app -am -DskipTests

# Démarrer les services (PostgreSQL, Redis, application)
docker compose up --build -d

# Vérifier que tout fonctionne
docker compose ps
```

L'application est accessible sur http://localhost:8080

## Interface de démonstration

Ouvrez http://localhost:8080 dans votre navigateur. L'interface permet de :

- **Visualiser le carnet d'ordres** en temps réel via WebSocket
- **Placer des ordres** LIMIT ou MARKET
- **Changer de compte** entre Alice, Bob et Chloé
- **Annuler des ordres** ouverts
- **Voir les transactions** récentes

## Exécuter le scénario de référence

```bash
# Depuis le répertoire du projet
bash scripts/demo.sh http://localhost:8080
```

Le script vérifie automatiquement chaque étape du scénario de référence et renvoie un code non nul en cas d'écart.

## Construire et tester localement

```bash
# Compilation et tests unitaires (sans Docker pour PostgreSQL/Redis)
./mvnw -B verify

# Tests du cœur uniquement (sans dépendance externe)
./mvnw -B test -pl matching-core

# Construction sans tests
./mvnw -B package -DskipTests
```

## Lancer les benchmarks

```bash
./mvnw -B package -pl benchmarks -am -DskipTests
java -jar benchmarks/target/benchmarks.jar
```

## Comptes de démonstration

| Compte | Jeton d'authentification |
|--------|--------------------------|
| Alice  | `demo-token-alice` |
| Bob    | `demo-token-bob` |
| Chloé  | `demo-token-chloe` |

## Exemple curl

```bash
# Placer un ordre de vente LIMIT
curl -X POST http://localhost:8080/api/v1/orders \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer demo-token-alice" \
  -H "Idempotency-Key: mon-ordre-1" \
  -d '{"symbol":"ALPHA-USD","side":"SELL","type":"LIMIT","price":"100.00","quantity":5}'

# Consulter le carnet d'ordres
curl http://localhost:8080/api/v1/books/ALPHA-USD?depth=10

# Voir les transactions récentes
curl http://localhost:8080/api/v1/trades?symbol=ALPHA-USD&limit=10
```

## Arrêter les services

```bash
# Arrêter sans supprimer les données
docker compose down

# Arrêter et supprimer les volumes (perte de données)
docker compose down -v
```

## PowerShell (Windows)

```powershell
# Construire puis démarrer
./mvnw -B package -pl trading-app -am -DskipTests
docker compose up --build -d

# Exécuter la démo (avec Git Bash)
bash scripts/demo.sh http://localhost:8080

# Arrêter
docker compose down
```

## Dépannage

- **Port 8080 occupé** : publiez l'application sur un autre port avec
  `APP_PORT=8090 docker compose up -d`, puis visez ce port dans l'URL
  (`bash scripts/demo.sh http://localhost:8090`)
- **Erreur de connexion PostgreSQL** : attendez que le healthcheck passe (`docker compose ps`)
- **Redis indisponible** : l'application fonctionne en mode dégradé sans cache
