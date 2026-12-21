# Password hash migration and validation

OpenMRS supports Argon2id password hashing. Set `security.passwordEncoder=argon2` in `openmrs-runtime.properties` to enable Argon2id for new and changed passwords. Existing unprefixed SHA-1 and SHA-512 hashes continue to authenticate, and a successful login re-hashes the stored value with Argon2id when this setting is enabled. No password reset or bulk database migration is required.

## Behavior

- With `security.passwordEncoder=argon2`, new users and password changes are stored as `{argon2}$argon2id$...`.
- Legacy SHA-1 and SHA-512 hashes are verified through the fallback encoder.
- With Argon2 enabled, a successful login upgrades a legacy hash in the same transaction as that login.
- A failed upgrade is logged and does not fail the login itself.
- The conditional update skips the write if the hash changed after it was read.
- The default empty value for `security.passwordEncoder` keeps newly written hashes legacy, while still verifying Argon2 hashes.

Argon2id work factors are configurable with `security.argon2.memory`, `security.argon2.iterations`, and `security.argon2.parallelism`. Defaults are `19456`, `2`, and `1` respectively.

## Verification

Run the automated checks with:

```sh
mvn -pl api -Dtest=PasswordMigrationIT,PasswordMigrationPerformanceIT -DfailIfNoTests=false test
```

The performance test accepts:

```sh
mvn -pl api -Dtest=PasswordMigrationPerformanceIT -DfailIfNoTests=false \
  -Dpassword.migration.users=1000 -Dpassword.migration.maxMs=120000 test
```

To inspect a deployed database:

```sh
OMRS_DB_PASSWORD=... scripts/verify-password-migration.sh \
  -t postgresql -h db.example.org -P 5432 -d openmrs -u openmrs
```

The script prints active-user counts by hash type and lists users whose hashes have not yet been upgraded.

## Monitoring

Watch application logs for:

- `Successfully upgraded password hash for user:` at INFO for each upgrade.
- `Failed to upgrade password hash for user` at ERROR for a failed upgrade.
- `Malformed argon2 password hash` at WARN for a stored hash that cannot be parsed.

A login-driven migration naturally leaves legacy hashes in place for users who do not log in. Run the verification script after the expected user population has logged in and confirm that `legacy_hashes` and `other_hashes` are acceptable.

## Rollback

Changing `security.passwordEncoder` to an empty value keeps this build running with legacy writes, and Argon2-prefixed hashes still authenticate.

Rolling back to an OpenMRS build from before Argon2 support is different: that build cannot authenticate Argon2-prefixed hashes. Before such a rollback, either restore `users.password` and `users.salt` from a pre-deployment backup for accounts that have logged in, or force a password reset for those accounts. There is no automatic conversion back to legacy hashes because the original hash is not retained after a successful upgrade.
