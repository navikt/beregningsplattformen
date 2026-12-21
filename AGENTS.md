# AGENTS.md — beregningsplattformen

Beregningsplattformen mottar oppdrag og beregner utbetalinger for Navs økonomiplattform. Se [README-en](README.md#struktur) for oversikt over appene og bibliotekene.

## Build & Test Commands

Følg [gradle-oppsett](.github/skills/gradle-oppsett/SKILL.md) når du endrer Gradle-filer eller legger til moduler.
Følg [bruk-av-biblioteker](.github/skills/bruk-av-biblioteker/SKILL.md) når du velger eller bruker interne biblioteker under `libs/`, eller endrer et biblioteks offentlige API.
Ved endringer i `libs/` som kan påvirke funksjonaliteten, skal du alltid oppdatere `bruk-av-biblioteker` i samme endring. Oppdater også andre skills som beskriver den berørte funksjonaliteten.

Endrer du bare Markdown eller filer under `dokumentasjon/`, kontroller dokumentasjonen uten å kjøre Gradle-bygg, tester eller deploy.

```bash
./gradlew test      # Run tests
./gradlew build     # Build
```

## Project Structure

```text
apps/
build-logic/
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

- Opprett en branch og send endringer som pull request mot `main`. PR-workflowen kjører `:check` for hver Gradle-modul som `paavirkedeModuler` finner ut fra endringene mot målbranchen. Workflows alene sier ikke om PR-er krever godkjenning eller hvilken merge-metode teamet bruker.
- Ved PR-er og push til `main` viser GitHub Actions Summary [testdekning fra Kover](.github/workflows/README.md#testdekning) for påvirkede Kotlin-moduler, unntatt `:build-logic`.
- Push til `main` deployer påvirkede apper og tester de øvrige påvirkede modulene, inkludert bibliotekene. Testmiljøer deployes før prodmiljøer. Ved feilet kjøring på `main`: kjør den feilede workflowen på nytt, siden neste push bare tar med sine egne endringer.
- Alle Gradle-apper redeployes fra `main` hver mandag. Manuell deploy kan kjøres fra alle brancher til testmiljø, men bare fra `main` til prodmiljø. Frontenden i `apps/lab/frontend` har en egen workflow for deploy til `dev-gcp` ved relevante push til `main`, ukentlig og manuelt.
- Dependabot-PR-er for frontend-avhengigheter med labelen `javascript` kan merges automatisk når kravene i den delte workflowen og repoets branch-regler er oppfylt. Endringer i GitHub Actions-workflows utløser en egen zizmor-sjekk.
- Nye Gradle-moduler trenger normalt ikke egne workflows. Se `.github/workflows/README.md` for hvordan workflowene finner påvirkede moduler og deploymiljøer.

## Boundaries

### ✅ Always

- Run tests and ktlint after code and build changes
- Follow existing code patterns in the project
- Preserve existing code structure — do not reorganize or refactor beyond the task
- Validate all external input
- Use `sensitiveLogger` from `libs.log` for logs that belong in the restricted channel. Never use the standard logger for national identity numbers (fødselsnummer) or other PII.
- Keep this file in sync with the codebase when making changes that affect the information described here

### ⚠️ Ask First

- Changing authentication mechanisms
- Adding new dependencies
- Modifying database schema
- Creating new Flyway migrations (check the existing versions under `src/main/resources/db/migration/` in the module that owns the migration)

### 🚫 Never

- Commit secrets or credentials
- Skip input validation on external boundaries
- Commit or push changes unless the user explicitly asks you to

## Keeping This File Current

- Update this file whenever changes are made that affect the information described here
- Ensure that the guidelines and instructions remain accurate and relevant
