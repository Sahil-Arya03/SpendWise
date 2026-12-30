# Version control guide

How to use Git in the SpendWise repository. These are working conventions: no Git hooks or CI checks enforce them yet.

- **Remote:** `https://github.com/Sahil-Arya03/SpendWise.git` (`origin`)
- **Main branch:** `main`, which should always build and pass its tests

## Everyday workflow

1. Start from an up-to-date `main`:

   ```bash
   git switch main
   git pull
   git switch -c feat/category-chart
   ```

2. Make your change, then review exactly what will be committed:

   ```bash
   git status
   git diff
   git add app/src/main/java/spendwise/app/ui/home/HomeScreen.kt
   git diff --staged
   ```

   Add files by name. `git add .` makes it easy to include something by accident.

3. Run the [checks](#before-you-push), then commit and push:

   ```bash
   git commit -m "feat(ui): add category chart to home"
   git push -u origin feat/category-chart
   ```

4. Open a pull request into `main` on GitHub.

5. After it is merged, clean up:

   ```bash
   git switch main
   git pull
   git branch -d feat/category-chart
   ```

   After a squash merge, Git may say the branch is not fully merged. Confirm the pull request was merged, then use `git branch -D feat/category-chart`.

## Branch names

Use `type/short-description`, in lowercase with hyphens. Keep each branch to one change.

| Prefix | Use for | Example |
| --- | --- | --- |
| `feat/` | New behaviour | `feat/hdfc-sms` |
| `fix/` | Bug fixes | `fix/duplicate-refund` |
| `refactor/` | Restructuring without behaviour changes | `refactor/settings-screen` |
| `test/` | Tests only | `test/paytm-samples` |
| `docs/` | Documentation only | `docs/readme` |
| `chore/` | Build files and dependencies | `chore/update-compose` |

## Commit messages

Follow [Conventional Commits](https://www.conventionalcommits.org/):

```text
type(scope): summary

Optional body explaining why the change was needed.
```

- Use the same types as the branch prefixes.
- The scope is optional. Useful ones are `engine`, `capture`, `data`, `importer`, `location`, `security` and `ui`.
- Write the summary as an instruction, such as "add" rather than "added", and keep it under about 72 characters.
- Put one logical change in each commit.

```text
feat(importer): read Paytm statements with a missing time column
fix(engine): keep refunds separate from the original payment
chore: update Compose BOM
```

## Before you push

```bash
./gradlew :spendwise-engine:test assembleDebug
```

This runs the engine tests, builds the app and runs the offline audit. If you changed Android code, also run the device tests on an emulator or spare device:

```bash
./gradlew connectedDebugAndroidTest
```

## Pull requests

Keep them small, and explain what changed, why, and how you tested it. Before merging, check that:

- [ ] The build and tests pass.
- [ ] New behaviour has a test.
- [ ] No real payment data, account numbers or secrets are included.
- [ ] Any database change includes a migration and its schema file.
- [ ] The README is updated if setup, features or permissions changed.

Prefer **Squash and merge**, so each pull request becomes one commit on `main`.

## What not to commit

`.gitignore` already covers these:

| Ignored | Why |
| --- | --- |
| `local.properties` | Holds your own SDK path |
| `*.jks`, `*.keystore`, `keystore.properties`, `secrets.properties`, `.env` | Signing keys and secrets |
| `build/`, `.gradle/`, `.kotlin/`, `*.apk`, `*.aab` | Generated files |
| `*.hprof`, `*.log` | Dumps and logs, which can contain private data |
| `.idea/`, `.vscode/`, `*.iml` | Personal editor settings |

`.gitignore` does **not** cover the following, so watch for them:

- Bank or payment app statements (`.pdf`, `.xlsx`)
- App backups (`.swbk`, or `.mtbk` from before the rename)
- Screenshots or SMS exports with real details

When a test needs a real message, replace every name, number and reference with an invented one.

**If a secret is pushed,** treat it as exposed and replace it straight away. Deleting it in a later commit does not remove it from the history.

## Files that must be committed

- `app/schemas/`: Room uses these files to build automatic migrations.
- `gradlew`, `gradlew.bat` and `gradle/wrapper/`, including the `.jar`: these give everyone the same Gradle version. `spendwise-engine` has its own copy.
- `gradle/libs.versions.toml`: the app's dependency versions.

The Kotlin version appears in both `gradle/libs.versions.toml` and `spendwise-engine/build.gradle.kts`. Update them together.

## Database changes

When you change a Room entity:

1. Increase `version` in `SpendWiseDatabase.kt`.
2. Add a migration, such as `AutoMigration(from = 2, to = 3)`. Renaming or deleting a table or column needs extra instructions or a manual migration.
3. Build the app, which writes `app/schemas/spendwise.app.data.SpendWiseDatabase/3.json`.
4. Commit the code and the new schema file together.

Never edit the schema file of a version that has already been released. If two branches add the same version number, the one merged second must take the next number and regenerate its schema file.

## Updating a branch and fixing conflicts

```bash
git fetch origin
git merge origin/main
```

If Git reports conflicts, open each file listed by `git status`, keep the correct code and remove the `<<<<<<<`, `=======` and `>>>>>>>` markers. Then:

```bash
git add path/to/resolved-file
git commit
```

Run the checks again afterwards. To abandon the merge instead, use `git merge --abort`.

## Undoing things

| Situation | Command |
| --- | --- |
| Unstage a file, keeping its changes | `git restore --staged <file>` |
| Discard uncommitted changes to a file (permanent) | `git restore <file>` |
| Change the last commit, before pushing | `git commit --amend` |
| Undo the last commit but keep its changes, before pushing | `git reset --soft HEAD~1` |
| Undo a commit that was already pushed | `git revert <commit>` |
| Set work aside, then bring it back | `git stash`, then `git stash pop` |
| Find a commit that seems lost | `git reflog` |

Do not force-push to `main`. Use `git revert`, which keeps the history intact.

## Releases

No release has been tagged yet. The version lives in `app/build.gradle.kts`:

- `versionName` is what users see, such as `0.1`. Use `MAJOR.MINOR.PATCH` from the next release on.
- `versionCode` is a whole number that must increase with every release.

To make a release:

1. Update both values in a pull request and merge it.
2. Tag the merged commit:

   ```bash
   git switch main
   git pull
   git tag -a v0.2.0 -m "SpendWise 0.2.0"
   git push origin v0.2.0
   ```

3. Create a GitHub release from the tag and list what changed.

Release signing is not configured yet. Set it up before sharing a release build, and keep the keystore and its passwords out of Git.
