# Chat Application - VTelegramme

A full-stack chat application consisting of a backend service and a frontend UI, built with Java (Spring Boot) and Angular. This project includes Dockerized services for both the backend and frontend, allowing for easy deployment.

## Project Structure

- **chat-service**: Spring Boot backend service that provides RESTful APIs and manages chat-related logic.
- **chat-web-ui**: Angular frontend that communicates with the backend and displays the chat interface.

## Local k3d stack

From the root of this repository, run:

```sh
make local-up
```

Open [the interface](http://localhost:8081) or point Bruno at `http://localhost:8081`. Traefik routes `/api`, `/v3/api-docs` and `/ws` to Chat. nginx serves the other paths. The browser reads the public API origin from `/runtime-config.js`.

Use a running Docker Engine, Git, Make, Bash, curl, jq, OpenSSL and Python 3. Install [k3d 5.8.3](https://github.com/k3d-io/k3d/releases/tag/v5.8.3), [Helm 3.17.3](https://github.com/helm/helm/releases/tag/v3.17.3) and [kubectl 1.32.3](https://kubernetes.io/releases/download/) on PATH. The first run downloads build dependencies and images. The command checks out the pinned submodules, builds and imports the application images, starts k3s v1.32.3-k3s1 and waits for the release. All Kubernetes operations use cluster `vtelegramme` and namespace `vtelegramme-local`.

```sh
make local-smoke
```

The smoke check registers a fresh user and writes a message. It upgrades the installed release with the same values, restarts its PostgreSQL pod, and verifies the PVC identity and message history. Application credentials are generated once per namespace. Repeating `make local-up` keeps the Secret and the data.

Use `make local-up VALUES=deploy/values-test.yaml` to run two Chat replicas on the same local cluster. Run `make local-up` to return to one. The current STOMP broker keeps subscriptions in each JVM. To pause the cluster use `k3d cluster stop vtelegramme`; `make local-up` starts it again. Deleting the cluster also deletes its local database.

## Docker Compose

Initialize the pinned submodules with `git submodule update --init --recursive`, copy `.env.example` to `.env` and set your credentials. For a fresh PostgreSQL 17 volume, put the following in `docker-compose.override.yml`:

```yaml
services:
  chat_db:
    image: postgres:17
```

Run `docker compose up -d --build` and open [the interface](http://localhost:4200). API and SockJS use port 8080. PostgreSQL uses port 5432. Run `docker compose down` to stop the stack and keep its volume.
