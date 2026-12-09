# Devcontainer for the opencode-java port.
# Provides:
#   - JDK 21 (Temurin)  -> matches the work PC (OpenJDK 21 / Zulu); runs our Java port + tests
#   - bun + node        -> run the REAL upstream `opencode` as a parity oracle
#   - ripgrep           -> used by opencode AND by our port's search/grep tool
#   - git, jq, curl, unzip
#
# Base image already ships JDK 21, Maven, Gradle (we don't use Gradle, but it's harmless)
# and a non-root `vscode` user.
FROM mcr.microsoft.com/devcontainers/java:1-21-bookworm

# --- system tooling -------------------------------------------------------
# The base image ships a Yarn apt source whose signing key has rotated, which
# makes `apt-get update` fail. We don't need it (we use bun), so drop it first.
RUN rm -f /etc/apt/sources.list.d/yarn.list \
 && apt-get update \
 && apt-get install -y --no-install-recommends \
      ripgrep \
      jq \
      unzip \
      curl \
      ca-certificates \
 && rm -rf /var/lib/apt/lists/*

# --- node (LTS) for the JS/bun ecosystem ----------------------------------
ARG NODE_MAJOR=22
RUN curl -fsSL https://deb.nodesource.com/setup_${NODE_MAJOR}.x | bash - \
 && apt-get install -y --no-install-recommends nodejs \
 && rm -rf /var/lib/apt/lists/*

# --- bun (to run upstream opencode as the parity oracle) ------------------
# Installed for the non-root `vscode` user so it is on PATH in the dev shell.
USER vscode
ENV BUN_INSTALL=/home/vscode/.bun
RUN curl -fsSL https://bun.sh/install | bash
ENV PATH=${BUN_INSTALL}/bin:${PATH}

USER root
# Make bun visible for all users / non-login shells too.
RUN printf 'export BUN_INSTALL=/home/vscode/.bun\nexport PATH=$BUN_INSTALL/bin:$PATH\n' \
      > /etc/profile.d/bun.sh \
 && chmod +x /etc/profile.d/bun.sh

USER vscode
