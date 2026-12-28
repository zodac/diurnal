## New Features

### Secrets from Files

- Added the ability to read secrets from files (such as Compose secrets) instead of environment variables, so they are not visible in `docker inspect`
   - `DB_PASSWORD_FILE`, `NOTE_ENCRYPTION_KEY_FILE`, `NOTE_ENCRYPTION_PREVIOUS_KEYS_FILE` and `OIDC_CLIENT_SECRET_FILE` each take the path of a file
   - The application will not start if a file is missing, unreadable or empty, or if both a variable and its `_FILE` version are set
   - No configuration changes are needed, and the existing environment variables still work
