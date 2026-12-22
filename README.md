# AI-Powered Developer Productivity & Code Review Platform

An enterprise-ready, full-stack developer productivity and automated code review platform. Built with **Spring Boot 3 (Java 21)**, **PostgreSQL 16 + Flyway**, and **React 19 (Vite + Tailwind CSS)**, the platform integrates directly with the **GitHub REST API** and **Groq Cloud LLMs (Llama 3.3 70B)** to deliver diff-grounded architectural analysis, security vulnerability detection, bug identification, and versioned code quality scoring.

---

## 1. Architecture Overview

```text
               +-------------------------------------------+
               |           React 19 / Vite Client          |
               | (Tailwind CSS, React Router, Toastify)    |
               +-------------------------------------------+
                                     |
                         HTTPS / REST API (JWT)
                                     v
               +-------------------------------------------+
               |        Spring Boot 3.3 (Java 21)          |
               |  REST Controllers + Correlation Logging   |
               +-------------------------------------------+
                /         |             |             \
               /          |             |              \
              v           v             v               v
    +-------------+  +----------+  +----------+  +-------------+
    | Flyway +    |  | GitHub   |  | Groq AI  |  |  Security   |
    | PostgreSQL  |  | API/Diff |  | LLM API  |  | JWT + AES-  |
    | (HikariCP)  |  | Parser   |  | + Val.   |  | 256-GCM     |
    +-------------+  +----------+  +----------+  +-------------+
          ^
          |
    +-------------------+
    |      pgAdmin      |
    | (Database Studio) |
    +-------------------+
```

---

## 2. Tech Stack

### Frontend
- **Framework**: React 19 + Vite
- **Language**: JavaScript (ES6+)
- **Styling**: Tailwind CSS
- **Routing**: React Router DOM v7
- **HTTP Client**: Axios (Centralized API Layer with JWT Interceptor & error/timeout normalization)
- **Icons**: React Icons (Feather Icons)
- **Notifications**: React Toastify (Error, rate-limit, and validation warning notifications)

### Backend
- **Language & Runtime**: Java 21 LTS
- **Framework**: Spring Boot 3.3.4
- **Security**: Spring Security 6 + JJWT (Stateless JWT Bearer Auth) + BCrypt
- **Credential Encryption**: AES-256-GCM at-rest encryption (`TokenEncryptionService` + JPA `EncryptedTokenConverter`) for GitHub tokens
- **Persistence & Migrations**: Spring Data JPA / Hibernate (`ddl-auto: validate`) + **Flyway** + **PostgreSQL 16** (HikariCP)
- **Integrations**: Spring `RestClient` with explicit timeouts & error mapping for GitHub REST API and Groq Chat Completions
- **Diff Grounding**: `PullRequestDiffParser` + `ReviewFindingValidator` (validates AI findings against actual PR diff files & line numbers)
- **Observability**: Request correlation IDs (`X-Request-Id` / SLF4J MDC), structured logging, and sensitive token masking

### Infrastructure
- **Containerization**: Docker & Docker Compose
- **Database Administration**: pgAdmin 4 Container

---

## 3. Key Capabilities & Production Guarantees

1. **Real GitHub Integration**:
   - Verifies Personal Access Tokens directly against `GET /user` and validates optional username match.
   - Synchronizes real user repositories (`/user/repos`), pull requests (`/repos/{owner}/{repo}/pulls`), head commit SHAs, merged/closed/open states, and file patches (`/pulls/{n}/files`).
   - Surfaces explicit errors (401 invalid token, 403 scope/rate limit, 404 not found, timeouts) with zero silent demo fallbacks.

2. **Secure Token Storage**:
   - GitHub Personal Access Tokens are encrypted at rest with **AES-256-GCM** using a unique 96-bit random IV per value (`TOKEN_ENCRYPTION_KEY`).
   - Tokens are never returned in API responses, stored in frontend storage, or written to logs/error messages (`SensitiveDataMasker`).

3. **Robust Groq AI Integration & Diff-Grounded Findings**:
   - Handles API key misconfiguration, HTTP 429 rate limits (`Retry-After`), quota exhaustion, context-size rejections, timeouts, and malformed/unexpected JSON responses without generating fake reviews.
   - Annotates unified diffs with exact `[L<line>]` numbers before prompting Groq.
   - Validates every AI finding against the parsed PR diff to discard hallucinated file paths and invalid line numbers, returning transparent warnings when findings are filtered or large diffs are truncated.

4. **Versioned Review History & Repeat Analysis**:
   - Every PR analysis creates a sequential, immutable `Run #N` record (`run_number`, `commit_sha`, `diff_hash`, `custom_focus`, `warnings`) enforced by a `(pull_request_id, run_number)` unique index.
   - Concurrent duplicate analysis requests for the same PR are rejected with `409 Conflict`.
   - Dashboard issue counts and average quality scores reflect the latest review per PR.

5. **PostgreSQL Only**:
   - H2 has been completely removed; both local development and production use PostgreSQL 16 with Flyway schema migrations (`V1__init_schema.sql`, `V2__production_upgrades.sql`).

---

## 4. Database Migrations (Flyway)

Migrations live in `backend/src/main/resources/db/migration/`:
- `V1__init_schema.sql`: Core relational schema (`users`, `github_accounts`, `repositories`, `pull_requests`, `code_reviews`, `review_findings`, `teams`, `team_members`, `activities`).
- `V2__production_upgrades.sql`: Adds `head_sha`, review versioning columns (`run_number`, `commit_sha`, `diff_hash`, `custom_focus`, `warnings`), widens token/path columns, adds uniqueness constraints & indexes, and cleans up any legacy unencrypted mock tokens.

---

## 5. Environment Variables (`.env`)

Copy `.env.example` to `.env` and configure all required secrets:

```env
POSTGRES_HOST=localhost
POSTGRES_PORT=5432
POSTGRES_DB=code_review_db
POSTGRES_USER=postgres
POSTGRES_PASSWORD=postgres

JWT_SECRET=<strong-256-bit-secret>
JWT_EXPIRATION_MS=86400000

# Minimum 16 characters or 32-byte Base64 string for AES-256-GCM token encryption
TOKEN_ENCRYPTION_KEY=<strong-32-byte-base64-key>

GROQ_API_KEY=<your-groq-api-key>
GROQ_MODEL=llama-3.3-70b-versatile
GROQ_CONNECT_TIMEOUT_MS=10000
GROQ_READ_TIMEOUT_MS=60000
GROQ_MAX_DIFF_CHARS=28000

APP_SEED_USERS_ENABLED=false
```

---

## 6. Quick Start with Docker Compose

Build and run all 4 containers (`postgres`, `pgadmin`, `backend`, `frontend`):

```bash
docker compose up --build
```

### Accessing Services
- **Frontend Web UI**: [http://localhost:5173](http://localhost:5173)
- **Backend Health**: [http://localhost:8080/api/health](http://localhost:8080/api/health)
- **pgAdmin 4**: [http://localhost:5050](http://localhost:5050)

---

## 7. Local Development (PostgreSQL Required)

1. Start PostgreSQL (for example, via Docker):
   ```bash
   docker compose up -d postgres
   ```
2. Export environment variables from `.env` (including `TOKEN_ENCRYPTION_KEY`, `JWT_SECRET`, `GROQ_API_KEY`, and `POSTGRES_*`), then start the backend:
   ```bash
   cd backend
   mvn spring-boot:run
   ```
3. Start the frontend:
   ```bash
   cd frontend
   npm install
   npm run dev
   ```

---

## 8. Running Tests & Verification

### Backend Tests
```bash
cd backend
mvn test
```

### Frontend Lint & Build
```bash
cd frontend
npm run lint
npm run build
```
