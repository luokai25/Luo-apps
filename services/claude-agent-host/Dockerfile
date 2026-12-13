FROM node:22-bookworm-slim
ENV NODE_ENV=production PORT=8787 LUO_WORKSPACE=/workspace CLAUDE_CONFIG_DIR=/tmp/claude-config
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates git && rm -rf /var/lib/apt/lists/*
RUN npm install --global @anthropic-ai/claude-code@2.1.346 && claude --version
WORKDIR /opt/luo-agent
COPY package.json ./
RUN npm install --omit=dev --no-audit --no-fund
COPY policy.mjs worker.mjs ./
RUN useradd --system --uid 10001 --create-home --home-dir /home/luo-agent luo-agent \
 && mkdir -p /workspace /tmp/claude-config \
 && chown -R luo-agent:luo-agent /opt/luo-agent /workspace /tmp/claude-config /home/luo-agent
USER 10001:10001
EXPOSE 8787
CMD ["node", "worker.mjs"]