FROM node:22-alpine
RUN apk add --no-cache docker-cli
ENV NODE_ENV=production PORT=8788
WORKDIR /opt/luo-agent-host
COPY policy.mjs host.mjs ./
EXPOSE 8788 8789
CMD ["node", "host.mjs"]