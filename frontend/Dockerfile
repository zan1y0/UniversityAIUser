# 职责：在构建阶段安装前端依赖并打包，运行阶段使用 Nginx 提供 dist 静态资源。
# 配合文件：deploy/nginx.conf 负责 SPA 路由回退和后端 API 反向代理。
# 文件说明：前端容器构建配置，编译 Vue 静态资源并通过 Web 服务镜像提供页面。
FROM node:22-alpine AS build
WORKDIR /app
COPY package*.json ./
RUN npm ci
COPY . .
ARG VITE_APP_MODE=live
ENV VITE_APP_MODE=$VITE_APP_MODE
ENV VITE_API_BASE=/api/v1
ENV NODE_OPTIONS=--max-old-space-size=2048
RUN npm run build
FROM nginx:stable-alpine
ENV APP_HTTPS_PORT=443
COPY deploy/nginx.conf /etc/nginx/templates/default.conf.template
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80 443
