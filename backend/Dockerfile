FROM node:24-bookworm-slim

RUN apt-get update \
    && apt-get install -y --no-install-recommends openssl \
    && rm -rf /var/lib/apt/lists/* \
    && npm install --global pnpm@10.34.0

WORKDIR /app/backend
COPY backend/package.json backend/pnpm-lock.yaml ./
RUN pnpm install --prod --frozen-lockfile

COPY backend/src ./src
COPY backend/public ./public
COPY backend/scripts/migrate.js backend/scripts/migrate-collaboration.js backend/scripts/seed.js backend/scripts/docker-start.mjs ./scripts/
COPY database/zolo_mysql.sql /app/database/zolo_mysql.sql

RUN mkdir -p uploads certs && chown -R node:node /app
USER node
EXPOSE 3000 3443
CMD ["node", "scripts/docker-start.mjs"]
