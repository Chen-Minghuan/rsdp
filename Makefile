.PHONY: test-web test-entry test-cad test-full help infra init-db seed seed-dev dev prod test clean lint build backend frontend check-size

POSTGRES_USER ?= rsdp
POSTGRES_PASSWORD ?= rsdp

help: ## 显示可用命令
	@echo "RSDP 可用命令："
	@grep -E '^[a-zA-Z_-]+:.*?## .*$$' $(MAKEFILE_LIST) | sort | awk 'BEGIN {FS = ":.*?## "}; {printf "  \033[36m%-15s\033[0m %s\n", $$1, $$2}'

infra: ## 启动基础设施（PostgreSQL + Redis + MinIO），不含后端/前端/AI
	docker compose -f deploy/docker-compose.yml up -d postgres redis minio

infra-ai: ## 启动包含 Ollama 的基础设施（需要 NVIDIA GPU）
	docker compose -f deploy/docker-compose.yml up -d postgres ollama redis minio

init-db: ## 初始化 PostgreSQL 数据库（需先启动 postgres；schema/ 基线 + 字典种子按字母序逐文件执行）
	@docker exec -i rsdp-postgres sh -c 'for f in /docker-entrypoint-initdb.d/*.sql; do \
		echo "执行 $$f"; \
		psql -U "$(POSTGRES_USER)" -d rsdp -v ON_ERROR_STOP=1 -f "$$f" || exit 1; \
	done'
	@echo "数据库初始化完成"

seed: ## 导入 PostgreSQL 字典种子数据
	@docker exec -i rsdp-postgres psql -U $(POSTGRES_USER) -d rsdp -v ON_ERROR_STOP=1 \
		< database/schema/zz_seed.sql
	@echo "字典种子数据导入完成"

seed-style: ## 导入风格数据库案例/元素/公式种子数据
	@docker exec -i rsdp-postgres psql -U $(POSTGRES_USER) -d rsdp -v ON_ERROR_STOP=1 \
		< database/seed_style_knowledge.sql
	@echo "风格数据库种子数据导入完成"

seed-dev: ## 导入开发/演示种子（弱口令测试账号 + 演示工厂/产品；仅开发环境，绝不进生产；演示图片需另跑 scripts/seed-demo-data.sh）
	@docker exec -i rsdp-postgres psql -U $(POSTGRES_USER) -d rsdp -v ON_ERROR_STOP=1 \
		< database/seed_dev_data.sql
	@echo "开发/演示种子数据导入完成"

dev: ## 本地开发：启动基础设施 + 数据库（默认不含 Ollama）
	make infra
	@echo "等待 PostgreSQL 就绪..."
	@for i in 1 2 3 4 5 6 7 8 9 10; do \
		docker exec rsdp-postgres pg_isready -h 127.0.0.1 -U $(POSTGRES_USER) -d rsdp >/dev/null 2>&1 && break; \
		sleep 1; \
	done
	@docker exec rsdp-postgres pg_isready -h 127.0.0.1 -U $(POSTGRES_USER) -d rsdp >/dev/null
	make seed
	make seed-dev

prod: ## 生产部署：完整 Docker Compose 启动（需先复制 deploy/.env.example 为 deploy/.env）
	docker compose -f deploy/docker-compose.yml --env-file deploy/.env up -d

build: ## 构建前后端
	cd server && mvn clean package -DskipTests
	cd web && pnpm install && pnpm build

backend: ## 启动后端（需先启动 infra）
	cd server && mvn spring-boot:run -Dspring-boot.run.profiles=dev

frontend: ## 启动前端开发服务器
	cd web && pnpm install && pnpm dev

check-migration-sync: ## 校验 schema/ 重放与 Flyway V1+ 执行结果零差异（发布前必跑）
	./scripts/check_flyway_schema_sync.sh

check-size: ## 列出建议评审的大文件（只读）
	node scripts/check_source_size.js

test-entry: ## 隔离 pgvector 录入集成测试
	bash scripts/test_product_entry.sh

test-cad: ## CAD 解析回归
	dotnet test rsdp-cad-parser/tests/RsdpCadParser.Tests/RsdpCadParser.Tests.csproj

test-full: test-web test-cad ## 隔离库运行后端全套、录入集成、管理端及 CAD 回归
	RSDP_ENTRY_FULL=1 bash scripts/test_product_entry.sh

test: test-web ## 后端单元测试、管理端检查和源码检查脚本测试
	cd server && mvn test

test-web: ## 管理端及源码检查脚本测试
	node --test scripts/check_source_size.test.js
	cd web && pnpm install && pnpm type-check && pnpm lint
	cd web && pnpm test

lint: ## 代码检查
	cd server && mvn compile -DskipTests
	cd web && pnpm lint

clean: ## 清理容器、构建产物
	docker compose -f deploy/docker-compose.yml down -v
	cd server && mvn clean
	cd web && rm -rf dist node_modules
