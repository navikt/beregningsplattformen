# Workflows

De eksisterende workflowene fanger opp nye Gradle-moduler automatisk. Du trenger ikke lage en egen workflow for hver app eller hvert bibliotek.

Ved push til `main` finner Gradle-oppgaven `paavirkedeModuler` de påvirkede modulene. Workflowen deployer appene i `apper` og kjører `:test` for modulene i `resten`, inkludert alle påvirkede biblioteker.

Endringer som bare gjelder `apps/lab/frontend/`, utløser ikke Gradle-workflowene på PR eller ved push til `main`. Frontenden har egne workflows for PR-tester og deploy.

| Workflow | Når den kjører | Hva den gjør |
|---|---|---|
| `gradle-test-pull-request.yaml` | pull request | Kjører `:check` på alle påvirkede moduler. |
| `gradle-push-main.yaml` | push til `main` | Deployer påvirkede apper og tester de øvrige påvirkede modulene. |
| `gradle-test-coverage.yaml` | `workflow_call` | Samler Kover-rapportene i én tabell i GitHub Actions. |
| `gradle-scheduled-apps-main.yaml` | mandag kl. 05 UTC | Deployer alle Gradle-apper på nytt, også når de ikke er endret. |
| `gradle-manual-deploy.yaml` | manuelt | Deployer én app til ett miljø. `app` og `miljo` sendes til `./gradlew appDeployConfig`. Deploy til prod krever `main`. |
| `gradle-deploy-app.yaml` | `workflow_call` | Bygger og tester appen, bygger og publiserer Docker-imaget og deployer til valgte miljøer. Brukes av Gradle-workflowene for push, ukentlig og manuell deploy. |
| `lab-frontend-deploy-dev.yaml` | mandag kl. 05 UTC, relevante push til `main`, manuelt eller via `workflow_call` | Bygger og deployer lab-frontenden til `dev-gcp`. |
| `gradle-dependency-submission.yaml` | push til `main` eller manuelt fra `main` | Rapporterer Gradle-avhengigheter til GitHub. |
| `dependabot-automerge.yaml` | hverdager kl. 08 UTC, manuelt | Automerger kvalifiserte Dependabot-PR-er for frontend-avhengigheter med labelen `javascript`. |
| `zizmor-scan.yaml` | pull request og push til main ved workflow-endringer, manuelt | Skanner alle filer i `.github/workflows/` med zizmor for sikkerhetsproblemer. |

De gjenbrukbare stegene (bygg, image, Nais-deploy og automerge) ligger i [navikt/beregningsplattform-gha-workflows](https://github.com/navikt/beregningsplattform-gha-workflows).

## Dokumentasjonsendringer

Endringer som bare gjelder `*.md`-filer eller filer under `dokumentasjon/`, utløser ikke automatiske Gradle-tester, deploy eller rapportering av Gradle-avhengigheter. Markdown-filer i lab-frontenden utløser heller ikke frontenddeploy. Manuelle og ukentlige kjøringer er uendret.

Ved blandede endringer ser modulvalget bort fra dokumentasjonsfilene. Sjekk at workflowen starter ved store blandede endringer: GitHub evaluerer stifiltrene mot [maksimalt 300 endrede filer](https://docs.github.com/en/actions/reference/workflows-and-actions/workflow-syntax#git-diff-comparisons).

## Sammendrag i GitHub Actions

Jobben «Finn påvirkede moduler» viser hva workflowen planlegger å kjøre. For pull requests viser sammendraget modulene som skal testes. Ved push til `main` viser det appene med deploymiljøer og grupperer påvirkede undermoduler under appen de tilhører. Biblioteker og andre moduler, som `:build-logic`, vises separat.

Undermodulene har egne testjobber. Se jobbene i Actions for å sjekke om testene og deployen lyktes.

### Testdekning

Ved pull requests og push til `main` viser «Testdekning» hvor stor andel av linjene, grenene og metodene testene dekker i hver påvirket Kotlin-modul. Tallene gjelder hele modulen, ikke bare endrede linjer. `:build-logic` kjører tester uten Kover.

Den delte workflowen kjører testene med `-Pkover`. Deretter kjører den `koverXmlReport -x test` for å lage XML-rapporten uten å kjøre testene på nytt. Den lagrer rapporten som et eget artefakt i ett døgn. På `main` venter tabellen på deployjobbene, ikke omvendt.

«Mangler» betyr at rapporten mangler eller ikke kan leses. En strek betyr at det ikke finnes måledata for den kolonnen. Rapportfeil gir en advarsel. Feil i bygg eller tester stopper fortsatt jobben.

Lag en HTML-rapport lokalt med `./gradlew :libs:tid:koverHtmlReport -x ktlintFormat`. Åpne `libs/tid/build/reports/kover/html/index.html` i nettleseren. Vanlige bygg og tester kjører uten Kover hvis du ikke oppgir `-Pkover`.

## Påvirkede moduler

Oppgaven sammenligner `HEAD` med den felles stamfaren til `HEAD` og referansen du oppgir med `--siden`. Standardreferansen er `origin/main`. Resultatet er JSON:

```json
{"alle": [...], "apper": [...], "resten": [...], "testmoduler": [...]}
```

`testmoduler` inneholder modulene i `resten` med modulsti (`modul`), katalog (`katalog`) og artefaktnavn (`navn`).

En modul er påvirket når den har en endret fil som ikke er dokumentasjon, eller når den avhenger av en påvirket modul, direkte eller gjennom andre moduler.

Endrer du en global fil, blir alle moduler påvirket. De globale filene er `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml` og Gradle-wrapperen.

Endringer i `build-logic/build.gradle.kts`, `build-logic/settings.gradle.kts` eller `.gradle.kts`-filer under `build-logic/src/main/kotlin/` påvirker alle moduler, inkludert `:build-logic`. Andre endringer under `build-logic/` påvirker bare `:build-logic`.

Hvis Git ikke finner en felles stamfar, for eksempel etter en force-push, regnes alle moduler som påvirket, inkludert `:build-logic`.

Den ukentlige workflowen bruker `--alle-apper` for å ta med alle apper i `apper`, også de som ikke er endret.

## Apper

Gradle deployer moduler under `:apps` som har Naiserator-filer i `.nais`. `naiserator-dev.yaml` går til `dev-gcp` og `naiserator-prod.yaml` til `prod-gcp`. Gradle tester moduler uten slike filer, men deployer dem ikke.

For flere miljøer i samme cluster kan du legge til `-q` og et tall før `.yaml`. For eksempel går både `naiserator-dev-q1.yaml` og `naiserator-dev-q2.yaml` til `dev-gcp`.

Ved manuell deploy kan du oppgi filnavnet uten `.yaml`, en unik del av navnet eller clusternavnet hvis det finnes ett miljø i clusteret.

`gradle-deploy-app.yaml` deployer først alle testmiljøene. Prodmiljøene deployes bare hvis ingen testmiljøer feilet, eller hvis appen ikke har noen.

Imaget bygges fra `.nais/Dockerfile` og får navnet til modulen uten `:apps:`, for eksempel `lab-backend`.

## Begrensninger på main

`gradle-push-main.yaml` regner endringer fra `github.event.before`, altså forrige commit på main før pushen. Det gir to begrensninger:

- Feiler en kjøring, tar ikke neste push med seg endringene derfra. Kjør den feilede kjøringen på nytt.
- Push-main og scheduled deler concurrency-gruppen `gradle-main-deploy`. GitHub lar bare én kjøring vente i køen. Kommer det en ny, avbrytes den som venter, og endringene i den blir ikke deployet.

## Automatisk merge av frontend-avhengigheter

[dependabot-automerge.yaml](dependabot-automerge.yaml) kjører mandag til fredag kl. 08 UTC
og kan startes manuelt. Den bruker den delte automerge-workflowen med `APP_ID` og `PRIVATE_KEY`.

Bare Dependabot-PR-er med labelen `javascript` vurderes.
Dependabot setter denne labelen automatisk på npm-oppdateringer.
I dette repoet gjelder det `apps/lab/frontend` og `apps/lab/frontend/server`.
Ikke sett labelen på PR-er for backend eller GitHub Actions.
Eksisterende PR-er uten labelen blir ikke vurdert.

Workflowen angir hvilken label PR-en må ha, og hvordan den merges:

```yaml
with:
  merge-method: squash
  required-labels: javascript
```

Resten bruker standardverdiene i den pinnede versjonen av den delte workflowen:
PR-ene må være minst to dager gamle, og alle avhengighetene i PR-en må være patch- eller minor-oppdateringer.
Workflowen godkjenner og merger kvalifiserte PR-er med squash når sjekkene i automerge-actionen og repoets branchregler tillater det.
Major-oppdateringer må håndteres manuelt.
Påkrevde frontend-bygg og tester må konfigureres som CI-sjekker; automerge-workflowen kjører dem ikke selv.

GitHub App-en må ha tilgang til repoet og nødvendige rettigheter til å godkjenne og merge PR-er.
Den delte workflowen har også sperreperioder for helger, 1. mai, 17. mai og 24. desember til 3. januar.

## Sikkerhetssjekk med zizmor

[zizmor](https://docs.zizmor.sh/) analyserer GitHub Actions-workflows for sikkerhetsproblemer,
for eksempel for brede tilganger, ukritisk videreføring av secrets og utrygg bruk av uttrykk i shell-kommandoer.
Det skanner workflow-konfigurasjonen, ikke applikasjonskoden eller avhengighetene.

Workflowen [zizmor-scan.yaml](zizmor-scan.yaml) kjører når `.yaml`- eller `.yml`-filer
under `.github/workflows/` endres i en pull request eller ved push til `main`.
Den kan også startes manuelt fra Actions-fanen. Hver kjøring skanner hele `.github/workflows/`,
ikke bare filene som er endret.

Jobben feiler ved funn som ikke er eksplisitt unntatt. Se jobbens logg for regel, fil og linjenummer.
Skanningen blokkerer bare merge dersom den er satt som en påkrevd sjekk i repoets branch-beskyttelse.

Installer zizmor på macOS med Homebrew:

```shell
brew install zizmor
```

Se [installasjonsveiledningen](https://docs.zizmor.sh/installation/) for andre plattformer.
Kjør deretter analysen fra prosjektroten:

```shell
zizmor .github/workflows/
```

## Kjøre lokalt

```sh
# Moduler påvirket av branchen din
./gradlew -q paavirkedeModuler

# Finne app deploy config
./gradlew -q appDeployConfig --app=trekk --miljo=dev

# Testene for build-logic
./gradlew :build-logic:test
```
