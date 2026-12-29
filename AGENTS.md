# CalorieLog development safeguards

The Samsung S22 connected to this project contains real user data. Treat its
database as production data.

## Mandatory safeguards

- Never run `connectedDebugAndroidTest` or any connected instrumentation test on the physical Samsung S22.
- Run instrumentation tests only on an isolated Android emulator with test data.
- Never uninstall CalorieLog or clear its application data during development.
- Never use the production database as a writable test database.
- Before installing an APK, create a verified, timestamped database backup in persistent Ubuntu storage outside `/tmp`.
- Verify SQLite integrity before and after installation.
- Preserve historical backups; never overwrite an existing backup.
- Never automatically restore or overwrite user data after detecting a discrepancy.
- Stop immediately and report unexpected data changes.

## Normal development workflow

1. Modify code.
2. Run unit tests with `./gradlew test`.
3. Build the debug APK with `./gradlew assembleDebug`.
4. Verify the target device and create a persistent, integrity-checked phone-database backup.
5. Install with `./gradlew installDebug` without uninstalling or clearing data.
6. Launch the application.
7. Verify database integrity and key record counts/data preservation.
8. Report the results, including any discrepancy.

Connected instrumentation tests are not part of the physical-device workflow.
Use an emulator and isolated test data for those tests.
