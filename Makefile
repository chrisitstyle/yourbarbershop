# Dedicated SonarQube commands do not need application credentials.
ifeq (,$(filter sonar-%,$(MAKECMDGOALS)))
ifneq (,$(wildcard .env))
include .env
export
endif
unexport SONAR_BACKEND_TOKEN SONAR_FRONTEND_TOKEN SONAR_TOKEN
endif

STRIPE_FORWARD_URL ?= http://localhost:8080/stripe/webhook
SONAR_COMPOSE ?= docker compose --env-file .env.sonar -f docker-compose.sonar.yml

.PHONY: help up up-nc up-v up-v-nc down stop restart ps db-up backend-up frontend-up logs logs-live logs-backend logs-frontend logs-db logs-valkey \
        backend-run backend-test backend-build frontend-install frontend-dev frontend-build \
        act-frontend act-backend act-db act-security db-shell valkey-shell \
        stripe-listen stripe-trigger clean clean-all \
        sonar-up sonar-down sonar-status sonar-logs sonar-backend sonar-frontend sonar-all
help:
	@echo "Available commands:"
	@echo ""
	@echo "Docker:"
	@echo "  make up                - Build and start all containers (keep volumes)"
	@echo "  make up-nc             - Build without Docker cache and start containers (keep volumes)"
	@echo "  make up-v              - Remove volumes, build and start all containers"
	@echo "  make up-v-nc           - Remove volumes, build without cache and start containers"
	@echo "  make down              - Stop containers and keep volumes"
	@echo "  make stop              - Stop containers without removing volumes"
	@echo "  make restart           - Restart Docker stack"
	@echo "  make ps                - Show running containers"
	@echo "  make db-up             - Start database and Valkey containers"
	@echo "  make backend-up        - Build and start backend container"
	@echo "  make frontend-up       - Build and start frontend container"
	@echo "  make clean             - Stop containers, remove volumes, orphans and unused Docker resources"
	@echo "  make clean-all         - Stop containers and remove project images plus all unused Docker images"
	@echo ""
	@echo "Logs:"
	@echo "  make logs              - Show logs from all services"
	@echo "  make logs-live         - Show only new logs from all services"
	@echo "  make logs-backend      - Show backend logs"
	@echo "  make logs-frontend     - Show frontend logs"
	@echo "  make logs-db           - Show database logs"
	@echo "  make logs-valkey       - Show Valkey logs"
	@echo ""
	@echo "Backend:"
	@echo "  make backend-run       - Run backend locally with the dev profile"
	@echo "  make backend-test      - Run backend tests"
	@echo "  make backend-build     - Clean and build backend"
	@echo ""
	@echo "Frontend:"
	@echo "  make frontend-install  - Install frontend dependencies"
	@echo "  make frontend-dev      - Run frontend development server"
	@echo "  make frontend-build    - Build frontend"
	@echo ""
	@echo "SonarQube:"
	@echo "  make sonar-up          - Start local SonarQube"
	@echo "  make sonar-down        - Stop SonarQube and keep volumes"
	@echo "  make sonar-status      - Show SonarQube containers"
	@echo "  make sonar-logs        - Show SonarQube logs"
	@echo "  make sonar-backend     - Run backend tests, JaCoCo, analysis and Quality Gate"
	@echo "  make sonar-frontend    - Run frontend tests, LCOV, analysis and Quality Gate"
	@echo "  make sonar-all         - Analyze backend and frontend sequentially"
	@echo ""
	@echo "GitHub Actions with act:"
	@echo "  make act-frontend      - Run frontend GitHub Actions workflow locally"
	@echo "  make act-backend       - Run backend GitHub Actions workflow locally"
	@echo "  make act-db            - Run database migration check workflow locally"
	@echo "  make act-security      - Run security audit workflow locally"
	@echo ""
	@echo "Stripe:"
	@echo "  make stripe-listen     - Listen for Stripe webhooks and forward them to backend"
	@echo "  make stripe-trigger    - Trigger checkout.session.completed Stripe event"
	@echo ""
	@echo "Shells:"
	@echo "  make db-shell          - Open MySQL shell inside database container"
	@echo "  make valkey-shell      - Open Valkey CLI inside Valkey container"
up:
	docker compose down
	docker compose up --build

up-nc:
	docker compose down
	docker compose build --no-cache
	docker compose up

up-v:
	docker compose down -v
	docker compose up --build

up-v-nc:
	docker compose down -v
	docker compose build --no-cache
	docker compose up

down:
	docker compose down

stop:
	docker compose down

restart:
	docker compose down
	docker compose up --build

ps:
	docker compose ps

db-up:
	docker compose up -d database valkey

backend-up:
	docker compose up -d --build backend

frontend-up:
	docker compose up -d --build --no-deps frontend

logs:
	docker compose logs -f
logs-live:
	docker compose logs -f --tail=0

logs-backend:
	docker compose logs -f backend

logs-frontend:
	docker compose logs -f frontend

logs-db:
	docker compose logs -f database

logs-valkey:
	docker compose logs -f valkey

backend-run:
	cd backend && ./gradlew bootRun --args='--spring.profiles.active=dev --spring.config.import=optional:file:.env[.properties]'

backend-test:
	cd backend && ./gradlew test

backend-build:
	cd backend && ./gradlew clean build
frontend-install:
	cd frontend && pnpm install

frontend-dev:
	cd frontend && pnpm run dev

frontend-build:
	cd frontend && pnpm run build

# SonarQube
sonar-up:
	$(SONAR_COMPOSE) up -d

sonar-down:
	$(SONAR_COMPOSE) down

sonar-status:
	$(SONAR_COMPOSE) ps

sonar-logs:
	$(SONAR_COMPOSE) logs -f sonarqube

# Read only the requested key as data. Keep its value out of Make and command lines.
define load_sonar_token
token="$$$(1)"; \
if [ -z "$$token" ] && [ -f .env.sonar.tokens ]; then \
	token=$$(sed -n 's/^$(1)=\([A-Za-z0-9_-]*\)\r*$$/\1/p' .env.sonar.tokens); \
fi; \
unset SONAR_BACKEND_TOKEN SONAR_FRONTEND_TOKEN SONAR_TOKEN; \
case "$$token" in \
	''|*[!A-Za-z0-9_-]*) echo "Set $(1) in the environment or .env.sonar.tokens." >&2; exit 1 ;; \
esac
endef

sonar-backend:
	@$(call load_sonar_token,SONAR_BACKEND_TOKEN); \
	cd backend && SONAR_TOKEN="$$token" sh ./gradlew sonar

sonar-frontend:
	@$(call load_sonar_token,SONAR_FRONTEND_TOKEN); \
	cd frontend && pnpm run test:coverage && SONAR_TOKEN="$$token" pnpm run sonar

sonar-all:
	$(MAKE) sonar-backend
	$(MAKE) sonar-frontend

act-frontend:
	act push -W .github/workflows/frontend-build.yml -j build-frontend

act-backend:
	act push -W .github/workflows/backend-build.yaml -j build --env-file .env.act

act-db:
	act push -W .github/workflows/db-migration-check.yaml -j validate-current-migrations

act-security:
	act push -W .github/workflows/security-audit.yaml -j audit-frontend
# Listen for Stripe webhooks and forward them to the backend.
# The --all-snapshot flag is required in newer Stripe CLI versions (v1.55+) to explicitly allow forwarding of all test events.
stripe-listen:
	stripe listen --api-key "$(STRIPE_SECRET_KEY)" --forward-to "$(STRIPE_FORWARD_URL)" --all-snapshot


stripe-trigger:
	stripe trigger checkout.session.completed --api-key "$(STRIPE_SECRET_KEY)"

db-shell:
	docker exec -it barbershop-db mysql -u root -p
valkey-shell:
	docker exec -it barbershop-valkey valkey-cli

clean:
	docker compose down -v --remove-orphans
	docker system prune -f

clean-all:
	docker compose down -v --remove-orphans --rmi all
	docker system prune -af
