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
