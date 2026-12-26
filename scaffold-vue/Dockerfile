# syntax=docker/dockerfile:1
FROM node:22-alpine AS build
WORKDIR /app
# 可选的 npm 镜像源；默认官方源。
ARG NPM_REGISTRY=https://registry.npmjs.org
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm \
    npm ci --registry="$NPM_REGISTRY" --cache=/root/.npm --no-audit --no-fund
COPY . .
RUN npm run build

FROM nginx:1.30-alpine
COPY docker/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
