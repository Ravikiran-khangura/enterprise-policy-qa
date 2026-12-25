#!/usr/bin/env python3
"""Upload app credentials from a dotenv file to Google Secret Manager."""

from __future__ import annotations

import argparse
import subprocess
import sys
from pathlib import Path

SECRET_ENV_VARS = {
    "GEMINI_API_KEY": "gemini-api-key",
    "OPENAI_COMPAT_API_KEY": "openai-compat-api-key",
    "PROD_DB_PASSWORD": "prod-db-password",
    "PROD_REDIS_PASSWORD": "prod-redis-password",
}
REQUIRED = (
    "GEMINI_API_KEY",
    "OPENAI_COMPAT_API_KEY",
    "PROD_DB_PASSWORD",
    "PROD_REDIS_PASSWORD",
)


def read_dotenv(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    for line_number, raw_line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("export "):
            line = line[len("export "):].lstrip()
        if "=" not in line:
            raise ValueError(f"Invalid dotenv entry on line {line_number}")
        name, value = line.split("=", 1)
        name = name.strip()
        value = value.strip()
        if len(value) >= 2 and value[0] == value[-1] and value[0] in "\"'":
            value = value[1:-1]
        if name in SECRET_ENV_VARS:
            values[name] = value
    return values


def run_gcloud(args: list[str], *, project: str, secret_value: str | None = None) -> subprocess.CompletedProcess[str]:
    command = ["gcloud", *args, "--project", project, "--quiet"]
    return subprocess.run(
        command,
        input=secret_value,
        text=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        check=False,
    )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--project", required=True, help="Google Cloud project ID")
    parser.add_argument("--service-account", required=True, help="Cloud Run runtime service-account email")
    parser.add_argument("--env-file", type=Path, default=Path(".env"), help="dotenv file (default: .env)")
    args = parser.parse_args()

    if not args.env_file.is_file():
        parser.error(f"dotenv file not found: {args.env_file}")

    try:
        values = read_dotenv(args.env_file)
    except (OSError, ValueError) as exc:
        print(f"Could not read dotenv file: {exc}", file=sys.stderr)
        return 2

    missing = [name for name in REQUIRED if not values.get(name)]
    if missing:
        print("Missing required non-empty variables: " + ", ".join(missing), file=sys.stderr)
        return 2

    enabled = [(name, secret) for name, secret in SECRET_ENV_VARS.items() if values.get(name)]
    for env_name, secret_name in enabled:
        describe = run_gcloud(["secrets", "describe", secret_name], project=args.project)
        if describe.returncode != 0:
            create = run_gcloud(
                ["secrets", "create", secret_name, "--replication-policy=automatic"],
                project=args.project,
            )
            if create.returncode != 0:
                print(f"Could not create secret {secret_name}; verify gcloud authentication and project permissions.", file=sys.stderr)
                return create.returncode or 1

        version = run_gcloud(
            ["secrets", "versions", "add", secret_name, "--data-file=-"],
            project=args.project,
            secret_value=values[env_name],
        )
        if version.returncode != 0:
            print(f"Could not add a new version for secret {secret_name}.", file=sys.stderr)
            return version.returncode or 1

        binding = run_gcloud(
            [
                "secrets", "add-iam-policy-binding", secret_name,
                f"--member=serviceAccount:{args.service_account}",
                "--role=roles/secretmanager.secretAccessor",
            ],
            project=args.project,
        )
        if binding.returncode != 0:
            print(f"Secret {secret_name} was uploaded, but IAM access could not be granted.", file=sys.stderr)
            return binding.returncode or 1
        print(f"Uploaded and granted runtime access: {secret_name}")

    print("Done. Secret values were not printed. Configure Cloud Run to map the secrets to their environment variable names.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
