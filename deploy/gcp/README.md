# Google Secret Manager setup (Cloud Run)

This project includes `scripts/upload-gcp-secrets.py` to upload API credentials from the local `.env` file to Google Secret Manager and grant one Cloud Run runtime service account access. The script never prints secret values. It creates a new secret version on every run; run it only when you intend to publish/rotate the values currently in `.env`.

## 1. Rotate exposed provider keys first

Because the previous Gemini and OpenAI values were exposed, revoke those values in Google AI Studio/OpenAI and create replacement keys before uploading. Put the replacements only into the ignored `.env` file. Do not paste keys into commands, tickets, screenshots, or source files. Uploading a value does **not** revoke it at its provider.

## 2. Prepare Google Cloud

Install and authenticate the Google Cloud CLI, select a project with billing enabled, and enable Secret Manager and Cloud Run APIs. Create a dedicated Cloud Run runtime service account. The identity running the upload script needs permission to create/update secrets and grant IAM policy bindings; the runtime service account receives `roles/secretmanager.secretAccessor` separately on each secret.

Do not use a broad project-wide accessor role if secret-level access is possible. Keep deployment and secret administration identities separate.

## 3. Upload keys

From the repository root, with the replacement keys in `.env`:

```sh
python3 scripts/upload-gcp-secrets.py \
  --project YOUR_GCP_PROJECT_ID \
  --service-account YOUR_CLOUD_RUN_SERVICE_ACCOUNT_EMAIL
```

The upload script requires non-empty `.env` entries for all four deployment credentials: `GEMINI_API_KEY`, `OPENAI_COMPAT_API_KEY`, `PROD_DB_PASSWORD`, and `PROD_REDIS_PASSWORD`. Generate or obtain the database and Redis credentials when creating those production services; configure each service to use the matching value before deployment. Secret IDs are `gemini-api-key`, `openai-compat-api-key`, `prod-db-password`, and `prod-redis-password`. The script adds a new `latest` version to existing secrets; it does not delete old versions or rotate provider credentials.

## 4. Deploy with secret references

Build and publish the application image using your normal CI pipeline. Deploy it to Cloud Run with the dedicated runtime service account, mapping secret versions to environment-variable names (replace all placeholders):

```sh
gcloud run deploy YOUR_CLOUD_RUN_SERVICE \
  --project YOUR_GCP_PROJECT_ID \
  --region YOUR_GCP_REGION \
  --image YOUR_IMAGE_REFERENCE \
  --service-account YOUR_CLOUD_RUN_SERVICE_ACCOUNT_EMAIL \
  --set-env-vars='SPRING_PROFILES_ACTIVE=multi-provider,production,OIDC_ISSUER_URI=YOUR_OIDC_ISSUER,OIDC_API_AUDIENCE=YOUR_API_AUDIENCE,PROD_DB_URL=YOUR_DATABASE_JDBC_URL,PROD_DB_USERNAME=YOUR_DATABASE_USERNAME,PROD_REDIS_HOST=YOUR_REDIS_HOST,PROD_POLICY_STORAGE_ROOT=/tmp/policy-objects' \
  --set-secrets='GEMINI_API_KEY=gemini-api-key:latest,OPENAI_COMPAT_API_KEY=openai-compat-api-key:latest,PROD_DB_PASSWORD=prod-db-password:latest,PROD_REDIS_PASSWORD=prod-redis-password:latest'
```

Cloud Run's writable filesystem is ephemeral. `/tmp` is only suitable for transient demo objects; use durable object storage for production policy files and set `PROD_POLICY_STORAGE_ROOT`/storage implementation accordingly. Configure network access from Cloud Run to PostgreSQL and Redis, TLS, backups, and least-privilege DB users. The current app's local filesystem adapter is not a substitute for durable shared production object storage.

The production profile validates JWT issuer, time, and audience; leaves health checks public; authenticates API/actuator routes; and requires the `policy.write` scope for policy mutations. Configure your OIDC provider and test real read/write tokens before exposing the service. Set only secrets corresponding to the services actually configured.

## 5. Rotate later

When a key needs rotation: create a replacement at its provider, update the matching variable in `.env`, rerun the upload script (a new Secret Manager version becomes `latest`), redeploy/restart Cloud Run so it refreshes the mounted environment, test provider calls, then revoke the former provider key. Do not repeatedly rotate keys that have not been exposed or otherwise compromised. Remove old Secret Manager versions according to your retention policy after confirming rollback is no longer needed.
