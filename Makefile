# Values stay in the inherited environment. Make only selects names for each goal.
public_settings := VITE_API_URL VITE_RECAPTCHA_SITE_KEY VITE_SUPABASE_PROJECTURL \
    VITE_SUPABASE_PUBLICAPIKEY VITE_SUPABASE_CDNURL
database_settings := MYSQL_DATABASE MYSQL_ROOT_PASSWORD
backend_settings := SPRING_DATASOURCE_URL SPRING_DATASOURCE_USERNAME SPRING_DATASOURCE_PASSWORD \
    VALKEY_HOST VALKEY_PORT JWT_SECRET_KEY JWT_EXPIRATION_HOURS JWT_ACCESS_EXPIRATION_MINUTES \
    REFRESH_TOKEN_DAYS REFRESH_COOKIE_SECURE REFRESH_COOKIE_SAME_SITE MAIL_USERNAME MAIL_PASSWORD \
    GOOGLE_CLIENT_ID GOOGLE_CLIENT_SECRET GITHUB_CLIENT_ID GITHUB_CLIENT_SECRET GOOGLE_RECAPTCHA_SECRET \
    STRIPE_SECRET_KEY STRIPE_WEBHOOK_SECRET FRONTEND_URL STRIPE_SUCCESS_URL STRIPE_CANCEL_URL \
    PAYMENT_LINK_SECRET PAYMENT_LINK_URL PAYMENT_LINK_VALIDITY_HOURS CHECKOUT_RECONCILIATION_ENABLED \
    CHECKOUT_RECONCILIATION_INTERVAL CHECKOUT_HOLD CHECKOUT_BATCH_SIZE CHECKOUT_MAX_ATTEMPTS \
    CHECKOUT_RETRY_DELAY CHECKOUT_INTERVENTION_TIME REFUND_RECONCILIATION_ENABLED

# Preserve host tooling on Windows, Git Bash and POSIX without exporting the application .env.
host_settings := PATH Path PATHEXT HOME USERPROFILE HOMEDRIVE HOMEPATH SystemRoot SYSTEMROOT \
    WINDIR windir SystemDrive SYSTEMDRIVE ComSpec COMSPEC TEMP TMP TMPDIR USER USERNAME \
    APPDATA LOCALAPPDATA ProgramData PROGRAMDATA ProgramFiles ProgramFiles(x86) OS \
    SHELL TERM LANG LC_% TZ CI XDG_CONFIG_HOME XDG_CACHE_HOME XDG_RUNTIME_DIR \
    MSYSTEM MSYS% CHERE_INVOKING SSH_AUTH_SOCK HTTP_PROXY HTTPS_PROXY NO_PROXY \
    http_proxy https_proxy no_proxy SSL_CERT_FILE SSL_CERT_DIR
java_settings := JAVA_HOME JAVA_OPTS JAVA_TOOL_OPTIONS JDK_JAVA_OPTIONS GRADLE_HOME GRADLE_USER_HOME GRADLE_OPTS
node_settings := PNPM_HOME COREPACK_HOME NODE_EXTRA_CA_CERTS NODE_OPTIONS
# Docker Desktop uses ProgramW6432 to locate CLI plugins such as Compose on Windows.
docker_settings := ProgramW6432 PROGRAMW6432 DOCKER_HOST DOCKER_CONFIG DOCKER_CONTEXT DOCKER_CERT_PATH DOCKER_TLS_VERIFY \
    DOCKER_DEFAULT_PLATFORM DOCKER_BUILDKIT BUILDX_BUILDER BUILDKIT_PROGRESS
compose_settings := $(docker_settings) COMPOSE_PROJECT_NAME COMPOSE_PARALLEL_LIMIT COMPOSE_PROGRESS

allow.up := $(compose_settings) $(public_settings) $(backend_settings) $(database_settings)
allow.up-nc := $(allow.up)
allow.up-v := $(allow.up)
allow.up-v-nc := $(allow.up)
allow.restart := $(allow.up)
allow.db-up := $(compose_settings) $(database_settings)
allow.backend-up := $(compose_settings) $(backend_settings) $(database_settings)
allow.frontend-up := $(compose_settings) $(public_settings)
allow.backend-run := $(java_settings) $(backend_settings) MYSQL_DATABASE MYSQL_USERNAME MYSQL_PASSWORD
allow.backend-test := $(java_settings) $(docker_settings) TESTCONTAINERS_%
allow.backend-build := $(allow.backend-test)
allow.frontend-install := $(node_settings)
allow.frontend-dev := $(node_settings) $(public_settings)
allow.frontend-build := $(allow.frontend-dev)
allow.stripe-listen := STRIPE_SECRET_KEY STRIPE_FORWARD_URL
allow.stripe-trigger := STRIPE_SECRET_KEY
allow.sonar-backend := $(allow.backend-test) SONAR_BACKEND_TOKEN
allow.sonar-frontend := $(node_settings) JAVA_HOME SONAR_FRONTEND_TOKEN
allow.sonar-all := $(allow.sonar-backend) $(allow.sonar-frontend)

ifneq (,$(filter stripe-listen stripe-trigger,$(MAKECMDGOALS)))
ifneq (,$(filter-out stripe-listen stripe-trigger help,$(MAKECMDGOALS)))
$(error Run Stripe targets separately from other tasks)
endif
endif

# Never let credentials enter recursive MAKEFLAGS through command-line assignments.
assignments := $(foreach name,$(.VARIABLES),$(if $(findstring command line,$(origin $(name))),$(name)))
ifneq (,$(filter-out $(host_settings) $(java_settings) $(node_settings) $(compose_settings),$(assignments)))
$(error Use environment variables or private configuration files, never Make arguments)
endif
allowed := $(host_settings) $(foreach goal,$(MAKECMDGOALS),$(allow.$(goal)))
ifneq (,$(filter down stop ps logs logs-% clean clean-all,$(MAKECMDGOALS)))
allowed += $(compose_settings)
endif
ifneq (,$(filter db-shell valkey-shell act-%,$(MAKECMDGOALS)))
allowed += $(docker_settings)
endif
ifneq (,$(filter sonar-up sonar-down sonar-status sonar-logs,$(MAKECMDGOALS)))
allowed += $(docker_settings) SONAR_DB_PASSWORD
endif
inherited := $(foreach name,$(.VARIABLES),$(if $(findstring environment,$(origin $(name))),$(name)))
override MAKEOVERRIDES :=
unexport $(filter-out $(allowed),$(inherited) $(assignments))

# A restart can include several commands. Limit overrides to the actual service startup.
compose_without_settings = unset $(backend_settings) $(database_settings) $(public_settings) && docker compose
SONAR_COMPOSE := docker compose --env-file .env.sonar -f docker-compose.sonar.yml
ACT_FILES := --secret-file scripts/empty.env --var-file scripts/empty.env --input-file scripts/empty.env --use-gitignore=true --bind=false

.DEFAULT_GOAL := help
targets := help up up-nc up-v up-v-nc down stop restart ps db-up backend-up frontend-up logs logs-live logs-backend logs-frontend logs-db logs-valkey \
        backend-run backend-test backend-build frontend-install frontend-dev frontend-build \
        act-frontend act-backend act-db act-security db-shell valkey-shell \
        stripe-listen stripe-trigger clean clean-all \
        sonar-up sonar-down sonar-status sonar-logs sonar-backend sonar-frontend sonar-all
.PHONY: $(targets)

# Each recursive Make selects its own settings, including during a dry run.
ifneq (,$(word 2,$(MAKECMDGOALS)))
$(targets):
	@$(MAKE) --no-print-directory $@
else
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
	@echo "  make stripe-listen     - Forward test webhooks to the local backend (secrets masked)"
	@echo "  make stripe-trigger    - Trigger a test checkout.session.completed event"
	@echo ""
	@echo "Shells:"
	@echo "  make db-shell          - Open MySQL shell inside database container"
	@echo "  make valkey-shell      - Open Valkey CLI inside Valkey container"
up:
	@$(compose_without_settings) down
	docker compose up --build

up-nc:
	@$(compose_without_settings) down
	@$(compose_without_settings) build --no-cache
	docker compose up

up-v:
	@$(compose_without_settings) down -v
	docker compose up --build

up-v-nc:
	@$(compose_without_settings) down -v
	@$(compose_without_settings) build --no-cache
	docker compose up

down:
	docker compose down

stop:
	docker compose down

restart:
	@$(compose_without_settings) down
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
	@node scripts/backend-run.mjs

backend-test:
	cd backend && sh ./gradlew test

backend-build:
	cd backend && sh ./gradlew clean build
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
	act push $(ACT_FILES) --env-file scripts/empty.env -W .github/workflows/frontend-build.yml -j build-frontend

act-backend:
	@node scripts/check-act-env.mjs
	act push $(ACT_FILES) --env-file .env.act -W .github/workflows/backend-build.yaml -j build

act-db:
	act push $(ACT_FILES) --env-file scripts/empty.env -W .github/workflows/db-migration-check.yaml -j validate-current-migrations

act-security:
	act push $(ACT_FILES) --env-file scripts/empty.env -W .github/workflows/security-audit.yaml -j audit-frontend

stripe-listen:
	@node scripts/stripe-cli.mjs listen

stripe-trigger:
	@node scripts/stripe-cli.mjs trigger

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
endif
