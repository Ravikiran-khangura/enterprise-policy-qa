# Enterprise Policy Q&A

Full-stack policy Q&A demo built with **Java 25**, **Spring Boot 4.1**, **Spring AI 2.0**, a responsive browser UI, **Google Gemini / Vertex AI** (with an **OpenAI-compatible** profile switch), **PostgreSQL 17 + pgvector 0.8+**, and **Redis 7**.

The browser UI is served by Spring Boot at `http://localhost:8080/`. It supports uploading/indexing policy documents, viewing active policies, and asking questions with source citations. The JSON API remains available under `/api/v1`.

## Key Capabilities

- **Multi-format async ingestion:** PDF (`PagePdfDocumentReader` + low-density scanned-PDF check), Markdown (`MarkdownDocumentReader`), TXT, and Office/HTML (`TikaDocumentReader`).
- **Structure-aware policy chunking:** Heading-stack breadcrumbs (`section_path`), page range tracking, Markdown table header preservation, cross-reference extraction (`HR-CONT-004`, `Section 3.2`), and version-independent body hashes.
- **Versioned registry & zero-downtime re-indexing:** Content-hash SHA-256 deduplication, optional incremental chunk embedding reuse, blue/green staging (`STAGED` → `ACTIVE`), atomic pointer flip with `SELECT ... FOR UPDATE`, and instant rollback.
- **Hybrid RAG retrieval:** Dense `pgvector` HNSW cosine search (`hnsw.iterative_scan = 'relaxed_order'`) fused with PostgreSQL `tsvector` full-text search via Reciprocal Rank Fusion (RRF), scoped strictly to active & effective versions.
- **Grounded citations & refusal:** Spring AI `RetrievalAugmentationAdvisor` + strict JSON schema + server-side `CitationVerifier` stripping hallucinated chunk IDs.
- **Redis acceleration & coordination:** Postgres-backed corpus epoch keys for O(1) atomic cache invalidation, query embedding cache, distributed ingestion locks, job progress hashes, and per-caller rate limiting.

## Quick Start

1. **Start infrastructure (PostgreSQL + pgvector and Redis):**
   ```bash
   docker compose up -d
   ```

2. **Configure environment variables:**
   ```bash
   cp .env.example .env
   export JAVA_HOME=/opt/homebrew/Cellar/openjdk/25/libexec/openjdk.jdk/Contents/Home
   export PATH="$JAVA_HOME/bin:$PATH"
   # Edit .env and replace the placeholder for the provider you intend to use.
   # Load those variables into this terminal before starting the service:
   set -a; source .env; set +a
   ```

   PostgreSQL is published on host port `5433` to avoid conflicts with a locally installed PostgreSQL server; the application defaults to this port.

   Obtain credentials from the selected provider; this project cannot generate API keys. Never paste real keys into source or committed YAML. `.env` is ignored by Git; commit `.env.example` only. Configure credentials for the provider selected at launch:

   | Provider | Required credential | Default chat model | Default embedding model |
   | --- | --- | --- | --- |
   | Gemini Developer API (`gemini-dev`, or `multi-provider`) | `GEMINI_API_KEY` from Google AI Studio | `gemini-3.8-flash` (`GEMINI_CHAT_MODEL`) | `gemini-embedding-001` (`GEMINI_EMBED_MODEL`) |
   | Vertex AI (`vertex-prod`) | Google Cloud ADC / Workload Identity, `GCP_PROJECT_ID`, optional `GCP_LOCATION` | `gemini-3.8-flash` | `gemini-embedding-001` |
   | OpenAI-compatible (`openai-dev`, or `multi-provider`) | `OPENAI_COMPAT_API_KEY` | `gpt-4o-mini` (`OPENAI_COMPAT_CHAT_MODEL`) | `text-embedding-3-small` (`OPENAI_COMPAT_EMBED_MODEL`) |

   The selected provider credential is used for both chat and text embeddings. In Gemini mode, `GEMINI_API_KEY` authenticates both; in OpenAI-compatible mode, `OPENAI_COMPAT_API_KEY` authenticates both. A compatible provider must support the configured chat and embedding models. Keep embedding dimensions at 1536 unless the database vector schema and all model settings are migrated together.

   The Q&A form's **Chat model** dropdown is loaded from `GET /api/v1/qa/models`. Defaults expose only the verified `gemini:gemini-3.8-flash` model. To enable alternatives, set `MULTI_PROVIDER_CHAT_MODELS` to comma-separated, provider-prefixed model IDs that are currently available to your accounts (for example, `gemini:<model-id>,openai:<model-id>`), then restart. Gemini 2.5 Flash is no longer available for this API account; OpenAI requests require an account with available credits. Each question submits its chosen chat model; Gemini remains the embedding provider so existing vectors stay compatible. Multi-provider chat calls use a 30-second provider timeout with long automatic retries disabled; the browser reports a timeout after 45 seconds. Temporary provider load, quotas, and account billing can still prevent an answer. Model calls can incur provider charges.

   **Credential safety:** keys previously pasted into a chat or committed must be revoked at the provider and replaced; rotation must be completed in Google AI Studio/OpenAI because this project cannot revoke provider credentials. Update local secret storage with the replacements. Do not include `.env` or live credentials in GitHub commits, screenshots, or LinkedIn posts. Use a restricted, low-quota development key for demos.

3. **Run the service:**
   ```bash
   # Dev (Gemini Developer API)
   mvn -Pgemini-dev spring-boot:run -Dspring-boot.run.profiles=gemini-dev

   # Production (Vertex AI via Workload Identity / ADC; ensure GEMINI_API_KEY is unset)
   mvn -Pvertex-prod spring-boot:run -Dspring-boot.run.profiles=vertex-prod

   # OpenAI-compatible development profile (OpenAI, Groq, vLLM, etc.)
   mvn -Popenai-dev spring-boot:run -Dspring-boot.run.profiles=openai-dev

   # Choose Gemini and OpenAI chat models per question (both keys required)
   mvn -Pmulti-provider spring-boot:run -Dspring-boot.run.profiles=multi-provider

   # Production API security (choose a provider/Maven profile and also activate production)
   mvn -Pmulti-provider spring-boot:run -Dspring-boot.run.profiles=multi-provider,production
   ```

   To switch profiles, stop the currently running service, set the required values in `.env`, load the file again in the terminal, and run the matching command above. The Maven profile supplies provider libraries; the Spring profile selects settings. Both must match. The multi-provider profile requires both `GEMINI_API_KEY` and `OPENAI_COMPAT_API_KEY`; Vertex uses its separate Google Cloud credentials. The `production` Spring profile requires `OIDC_ISSUER_URI`, `OIDC_API_AUDIENCE`, `PROD_DB_URL`, `PROD_DB_USERNAME`, `PROD_DB_PASSWORD`, `PROD_REDIS_HOST`, `PROD_REDIS_PASSWORD`, and `PROD_POLICY_STORAGE_ROOT`; supply them from your deployment's secret manager, not a committed `.env`. It validates bearer JWT issuer, time, and audience; keeps health public; requires authentication for `/api/**` and other actuator endpoints; and requires the `policy.write` scope to upload, activate, or delete policies. Paste an authorized OIDC access token in the UI's Access token field; it is held in page memory only. Configure the identity provider to issue these scopes and the expected audience.

4. **Open the web UI and check readiness:** visit `http://localhost:8080/`. The health endpoint is `http://localhost:8080/actuator/health`; `UP` confirms the app is running, not that the provider key/model can answer requests. The Q&A workflow needs at least one active policy effective on the selected policy date.

5. **Upload the sample policy:**
   ```bash
   curl -X POST http://localhost:8080/api/v1/policies/HR-LEAVE-001/versions \
     -F "file=@sample-policies/hr-leave-policy-v1.md;type=text/markdown" \
     -F 'metadata={"title":"Global Leave Policy","department":"HR","effectiveFrom":"2027-01-01","autoActivate":true,"incremental":true};type=application/json'
   ```

6. **Poll job status:**
   ```bash
   curl http://localhost:8080/api/v1/ingestion-jobs/<jobId>
   ```

7. **Ask a policy question:**
   ```bash
   curl -X POST http://localhost:8080/api/v1/qa/ask \
     -H "Content-Type: application/json" \
       -d '{"question":"How many weeks of paid parental leave do full-time employees get?","department":"Human Resources","asOfDate":"2027-02-01","model":"gemini-3.8-flash"}'
   ```

8. **Rollback / activate a specific version:**
   ```bash
   curl -X POST http://localhost:8080/api/v1/policies/HR-LEAVE-001/versions/1/activate
   ```

## Tests

```bash
# Unit tests (no Docker or AI API key required)
mvn test -Dtest='*Test' -Dexcludes='*IntegrationTest'

# Full test suite including Testcontainers pgvector integration test (requires Docker)
mvn test
```

## Notes

- The local profiles are a portfolio/demo configuration. Production JWT authentication and subject-based rate limiting are enabled with the `production` profile; configure authorization scopes/roles and test them against your identity provider before deployment. Continue using managed secrets, deployment-specific database credentials, request/provider timeouts, and operational monitoring. The Compose database password fallback is for local development only; set a unique secret outside local demos.
- For a Google Secret Manager + Cloud Run setup, see [deploy/gcp/README.md](deploy/gcp/README.md). It includes a helper that uploads credential values from `.env` without displaying them; revoke exposed provider keys separately before uploading replacements.
- The project is provided under the MIT License; see `LICENSE`.

- **Gemini 3.6+ / 3.8 parameters:** Sampling parameters (`temperature`, `top_p`, `top_k`) and prefilled model turns are intentionally omitted in both YAML configs and `AiClientConfig`.
- **Vertex AI credential precedence:** Never leave `GEMINI_API_KEY` or `GOOGLE_API_KEY` set in production Vertex AI environments.
- **3072-dim embeddings:** `V1__init_policy_qa_schema.sql` uses `vector(1536)` to stay under pgvector's 2,000-dimension HNSW limit for `vector`. To use 3,072 dimensions, switch the column to `halfvec(3072)` and the index operator class to `halfvec_cosine_ops`.
