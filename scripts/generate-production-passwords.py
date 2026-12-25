#!/usr/bin/env python3
"""Generate missing production DB/Redis passwords in the ignored local .env."""

from pathlib import Path
import os
import secrets
import stat

ENV_FILE = Path(__file__).resolve().parent.parent / ".env"
KEYS = ("PROD_DB_PASSWORD", "PROD_REDIS_PASSWORD")


def main() -> None:
    if not ENV_FILE.is_file():
        raise SystemExit(".env is missing; create it from .env.example before generating credentials.")
    if ".env" not in (ENV_FILE.parent / ".gitignore").read_text(encoding="utf-8").splitlines():
        raise SystemExit("Refusing to write credentials: .env is not explicitly ignored by .gitignore.")

    lines = ENV_FILE.read_text(encoding="utf-8").splitlines()
    values: dict[str, str] = {}
    for line in lines:
        stripped = line.strip()
        if not stripped or stripped.startswith("#") or "=" not in stripped:
            continue
        name, value = stripped.split("=", 1)
        values[name.removeprefix("export ").strip()] = value.strip().strip("\"'")

    missing = {key: secrets.token_urlsafe(36) for key in KEYS if not values.get(key)}
    if not missing:
        print("Both production passwords are already set; nothing changed (values hidden).")
        return

    output: list[str] = []
    written: set[str] = set()
    for line in lines:
        stripped = line.strip()
        name = stripped.split("=", 1)[0].removeprefix("export ").strip() if stripped and not stripped.startswith("#") and "=" in stripped else ""
        if name in missing:
            if name not in written:
                output.append(f"{name}={missing[name]}")
                written.add(name)
            continue
        output.append(line)
    for name, value in missing.items():
        if name not in written:
            output.append(f"{name}={value}")

    ENV_FILE.write_text("\n".join(output) + "\n", encoding="utf-8")
    os.chmod(ENV_FILE, 0o600)

    verified: dict[str, str] = {}
    for line in ENV_FILE.read_text(encoding="utf-8").splitlines():
        if line and not line.startswith("#") and "=" in line:
            name, value = line.split("=", 1)
            if name in KEYS:
                verified[name] = value
    if not all(verified.get(key) for key in KEYS) or verified[KEYS[0]] == verified[KEYS[1]]:
        raise SystemExit("Password verification failed; inspect .env locally without sharing its values.")
    if stat.S_IMODE(ENV_FILE.stat().st_mode) != 0o600:
        raise SystemExit("Could not apply required .env file permissions (0600).")

    print("Generated strong, distinct production DB and Redis passwords in ignored .env; values hidden; permissions set to 0600.")
    print("These are not applied to any server. Configure your production PostgreSQL and Redis services with the corresponding values before deployment.")


if __name__ == "__main__":
    main()
