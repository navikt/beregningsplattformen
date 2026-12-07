# AGENTS.md — beregningsplattformen

<!-- TODO: Describe what this application does -->

## Build & Test Commands

```bash
./gradlew test      # Run tests
./gradlew build     # Build
```

## Project Structure

```text
apps/
build-logic/
buildSrc/
docs/
dokumentasjon/
gradle/
libs/
```

## Code Style

### Test Names

Write Norwegian test names using æ, ø and å rather than transliterations such as ae, oe and aa.
This also applies to descriptions used to generate test names.

### Minimal Editing

When fixing a bug or implementing a feature, change only what is necessary.
Do not rename variables, restructure working code, or refactor beyond the task at hand.
Keep diffs small and focused so they are easy to review.

## Git Workflow

<!-- TODO: Document your branching and merge strategy -->

## Boundaries

### ✅ Always

- Run tests after changes
- Follow existing code patterns in the project
- Preserve existing code structure — do not reorganize or refactor beyond the task
- Validate all external input

### ⚠️ Ask First

- Changing authentication mechanisms
- Adding new dependencies
- Modifying database schema

### 🚫 Never

- Commit secrets or credentials
- Skip input validation on external boundaries
