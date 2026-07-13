FROM node:20-alpine

RUN apk add --no-cache curl python3

WORKDIR /app

COPY package*.json ./
RUN npm install --omit=dev

COPY . .

RUN chmod +x scripts/setup-keycloak.sh entrypoint.sh

EXPOSE 3000

CMD ["./entrypoint.sh"]
