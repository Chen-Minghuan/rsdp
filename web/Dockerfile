# RSDP 管理端前端（多阶段：依赖 → 测试 → 构建 → Nginx 运行）
# Jenkins 前端检查和正式镜像共用 test 阶段。两项耗时的页面初始化测试保留在本地回归中。

FROM node:20-alpine AS deps

WORKDIR /app

COPY package.json pnpm-lock.yaml* ./
RUN npm config set registry https://registry.npmmirror.com \
    && npm install -g pnpm@9 \
    && pnpm config set registry https://registry.npmmirror.com \
    && pnpm install --frozen-lockfile

FROM deps AS test
COPY . .
RUN pnpm type-check && pnpm lint && RSDP_SKIP_SLOW_VIEW_TESTS=1 pnpm test

FROM test AS builder
RUN pnpm build

FROM nginx:1.27-alpine

COPY --from=builder /app/dist /usr/share/nginx/html
COPY nginx.conf /etc/nginx/conf.d/default.conf

EXPOSE 80

CMD ["nginx", "-g", "daemon off;"]
