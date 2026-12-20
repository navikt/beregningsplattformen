---
name: gradle-sarbarheter
description: Rett åpne Dependabot-varsler for Gradle og frontend i navikt/beregningsplattformen. Vurder også om eksisterende sikkerhetsconstraints og overrides kan fjernes. Bruk ved «fiks sårbarheter», «fiks frontend-sårbarheter», «lukk sårbarheter» og «sjekk sikkerhetsconstraints». Ikke bruk til GitHub Actions eller generell sårbarhetsskanning.
compatibility: Krever jq og GitHub CLI (gh) med lesetilgang til Dependabot-varslene. Bruk repoets Gradle Wrapper og riktig JDK for Gradle, eller prosjektets låste pnpm-versjon og riktig Node.js-versjon for frontend.
---

# Fiks avhengighetssårbarheter i beregningsplattformen

## 1. Avgrens oppdraget

- Finn Git-roten, sjekk at GitHub-remote peker til `navikt/beregningsplattformen`, og kjør Gradle fra roten. Stopp hvis repoet ikke kan bekreftes. Følg `AGENTS.md` og eventuell mappeavgrensning fra brukeren.
- Behandle åpne Dependabot-varsler for Gradle og frontend, med mindre brukeren avgrenser oppdraget. Vurder også eksisterende sikkerhetsregler: constraints og midlertidige sikkerhets-BOM-er for Gradle, og sikkerhetsoverrides for frontend. Runtime, tester og byggeverktøy er omfattet når et varsel eller en eksisterende sikkerhetsregel gjelder dem.
- Ikke sjekk TPT eller Nais console, og ikke skann GitHub Actions eller images. Rapporter varsler utenfor oppdraget separat uten å endre dem.
- Registrer branch, commit og lokale endringer, også staged og untracked filer. Bevar brukerens arbeid. Skriv rapporter og hjelpefiler i sesjonsmappen, ikke i repoet. Ikke stage, commit, push, deploy, opprett PR eller lukk eller avvis varsler.
- Kjør kartlegging, målrettet retting og verifikasjon i samme oppdrag. Hvis brukeren ber om en rapport eller vil ta ett steg om gangen, følg avgrensningen og vent før neste steg.

### Når cplt blokkerer Gradle

Bruk `./gradlew` selv når det er tillatt. Hvis `proxy.forced` er aktiv og sperrer Gradle, eller du får `Could not connect to the Gradle daemon` i cplt, skal du ikke prøve på nytt med andre flagg eller endre sandbox-policyen. Fortsett med Dependabot-oppslag og lesing av byggfilene der det er mulig. Overlat Gradle-kjøringen til utvikleren:

1. Gi neste kommando for en terminal utenfor cplt. Oppgi absolutt sti til repoets rot og fyll inn konfigurasjoner og eventuelle Maven-koordinater. Velg en unik rapportfil per kjøring i en godkjent sesjonsmappe som begge har tilgang til. Sett den absolutte stien inn i kommandoen og si hvor rapporten blir skrevet. Be utvikleren melde om kjøringen lyktes, ikke oppgi stien. Les rapporten fra stien du satte inn. Rapportene skal ikke inn i Git, og utvikleren skal ikke dele tokens eller komplette feillogger med secrets.
2. Gi først kommandoen som skriver inventaret. Bruk inventaret til å gi kommandoene for referansegrafen og grafene for konkrete forsøk, med de samme berørte konfigurasjonene. Bruk samme checkout, commit og relevante lokale endringer for rapporter som sammenlignes, bortsett fra endringen som prøves. Be om nye rapporter hvis kildetilstanden har endret seg.
3. Fortsett først når rapportene for det aktuelle steget er tilgjengelige. For `vulnerabilityAuditGraph`, sjekk at `requestedConfigurations` dekker alle bestilte konfigurasjoner, at hver har valgte komponenter, og at `unresolvedFailures` er tom. Ved et forsøk uten en constraint skal `removedConstraints` vise de forventede deklarasjonene. Finnes det ikke tilstrekkelig bevis, behold regelen og rapporter «ikke kontrollert». Ikke bruk gamle rapporter eller en tom varselliste som erstatning.
4. Hvis du endrer byggfiler, gi utvikleren kommandoene for endelig graf, tester og bygg dersom Gradle fortsatt er blokkert. Behold status «delvis verifisert» eller «blokkert» til resultatene foreligger.

Inventar, graf og constraint-forsøk krever ikke Docker.

## 2. Hent åpne Dependabot-varsler

Bruk eksisterende `gh`-innlogging. `gh auth status` sjekker innloggingen, ikke lesetilgangen til varslene. Ikke skriv ut token eller andre secrets. Hent alle sider:

```sh
gh api --method GET --paginate --slurp \
  'repos/navikt/beregningsplattformen/dependabot/alerts?state=open&per_page=100'
```

Lagre responsen i sesjonsmappen. Flat ut sidene med `jq '[.[][]]'` etter en vellykket henting. Registrer tidspunkt, varselnummer og lenke, manifeststi, pakke, CVE/GHSA, sårbart intervall og første rettede versjon. Filtrer på manifeststi og økosystem etter at du har hentet hele listen. Hvis listen ikke kunne hentes fullstendig, rapporter «ikke kontrollert». Ikke omgå tilgangsavslag eller behandle en delvis respons som en tom liste. Fortsett bare med kontroller som har tilstrekkelig datagrunnlag.

Bruk steg 3–6 for Gradle og steg 7 for frontend. Kjør bare stegene som gjelder oppdraget.

### Kontroller Maven-versjoner for Gradle

Dependabot viser GitHubs registrerte avhengigheter, ikke nødvendigvis det Gradle velger lokalt. Sjekk den konkrete Maven-koordinaten og versjonen mot gjeldende advisories:

```sh
gh api --method GET --paginate --slurp /advisories \
  -f ecosystem=maven -f 'affects=GROUP:ARTIFACT@VERSION' -f per_page=100
```

Ikke bruk tekstsortering, generisk SemVer eller en hjemmelaget Maven-versjonssammenligner for å avgjøre om en versjon er berørt. Skill aktive og trukne advisories. Tvetydige versjonsgrenser eller utilgjengelige kilder gir «uavklart». Et vellykket oppslag uten treff gjelder bare kilden og versjonen du sjekket.

### Når cplt blokkerer GitHub Advisory Database

1. Ikke prøv samme oppslag via en annen kommando i cplt eller endre sandbox-policyen. Gi én ferdig `gh api`-kommando per versjon, med `--paginate --slurp` og konkret `GROUP:ARTIFACT@VERSION`. Velg en unik JSON-fil i den godkjente sesjonsmappen som begge har tilgang til. Sett den absolutte stien inn som omdirigering i kommandoen og si hvor rapporten blir skrevet. Be utvikleren kjøre kommandoene utenfor cplt med sin eksisterende `gh`-innlogging og melde om hver kommando lyktes. Ikke be om rapportstier, tokens eller feillogger med secrets.
2. Les rapporten fra stien du satte inn, og registrer tidspunktet fra rapportfila. Bruk rapporten først når kommandoen lyktes og rapporten inneholder gyldig, paginert JSON for den bestilte koordinaten og versjonen. Skill aktive og trukne advisories. En vellykket rapport med tomme sider betyr ingen treff for den versjonen. En manglende eller ufullstendig rapport, eller et tilgangsavslag utenfor cplt, betyr «ikke kontrollert». Ikke bruk antallet åpne Dependabot-varsler som erstatning.
3. Fortsett med uavhengige kontroller mens du venter. Ikke fjern en sikkerhetsregel som mangler et nødvendig oppslag, eller rapporter en retting som verifisert før oppslaget foreligger.

## 3. Finn versjonene Gradle faktisk velger

Følg [gradle-oppsett](../gradle-oppsett/SKILL.md) for å finne hvor avhengigheten er deklarert og hvilke moduler som kan bli påvirket. Bruk `settings.gradle.kts` til å finne prosjektene i `apps/` og `libs/`. Ta med `build-logic` hvis en avhengighet i det inkluderte bygget eller et delt katalogalias berøres. Velg konfigurasjoner etter bruksområdet, for eksempel `compileClasspath`, `runtimeClasspath`, `testCompileClasspath`, `testRuntimeClasspath` eller `ktlint`. Sjekk også moduler som får avhengigheten transitivt.

Bruk [Gradle-scriptet](scripts/dependency-audit.init.gradle) til å hente inventar og avhengighetsgrafer som JSON. Bruk en egen absolutt rapportsti i sesjonsmappen for hver kjøring. Bytt ut `SESSION` med den absolutte stien, og velg grafens konfigurasjoner fra inventaret:

```sh
./gradlew --no-configuration-cache --console=plain \
  -I .github/skills/gradle-sarbarheter/scripts/dependency-audit.init.gradle \
  -PvulnerabilityAuditOutput=SESSION/inventory.json \
  vulnerabilityAuditInventory

./gradlew --no-configuration-cache --console=plain \
  -I .github/skills/gradle-sarbarheter/scripts/dependency-audit.init.gradle \
  -PvulnerabilityAuditOutput=SESSION/baseline.json \
  -PvulnerabilityAuditConfigurations=:libs:log:runtimeClasspath,:libs:log:testRuntimeClasspath \
  vulnerabilityAuditGraph
```

Inventaret viser deklarasjoner for byggeclasspathen, men grafoppgaven løser bare prosjektkonfigurasjoner i det valgte bygget. Hovedbyggets rapport dekker ikke `build-logic`. Bruk `-p build-logic` for en separat inventar- eller grafkjøring med samme init-script. Oppgi en absolutt sti til init-scriptet og en egen rapportfil. I denne grafen heter rotprosjektets konfigurasjoner for eksempel `:runtimeClasspath` og `:testRuntimeClasspath`, ikke `:build-logic:runtimeClasspath`.

Skill Kotlin- og ktlint-pluginene på `build-logic` sin runtime-classpath fra selve lintverktøyet i Kotlin-modulenes `ktlint`-konfigurasjon. Bruk `buildEnvironment` for byggeclasspathen og `dependencyInsight` for å forklare versjonsvalg og avhengighetsstier:

```sh
./gradlew --console=plain :libs:log:dependencyInsight --configuration runtimeClasspath --dependency ch.qos.logback:logback-classic
./gradlew -p build-logic --console=plain dependencies --configuration runtimeClasspath
./gradlew --console=plain :libs:beregning:buildEnvironment
```

Disse kommandoene er eksempler, ikke en fast liste over hva som skal sjekkes. Lagre referansegrafen for alle berørte konfigurasjoner før du endrer noe. Oppgi hvilke grafer du ikke kunne hente, inkludert plugin-avhengigheter som rapporten ikke viser. En rapport med uløste avhengigheter er ikke verifisert selv om Gradle avslutter med kode 0.

## 4. Rett Gradle-funnet der versjonen eller regelen eies

1. Oppgrader først den direkte avhengigheten som trekker inn pakken, eller den eksisterende BOM-en hvis den styrer versjonen. Velg minste nødvendige stabile patch- eller minor-versjon som løser funnet.
2. Bruk eksisterende alias og `version.ref` i `gradle/libs.versions.toml`. Finn alle aliaser, moduler og plugin-er som deler nøkkelen før du endrer den. Sjekk også berørte konsumenter i `build-logic`. Ikke oppgrader urelaterte konsumenter for å unngå en lokal deklarasjon, og ikke spre versjonsnumre i modulenes byggfiler.
3. Hvis en direkte oppgradering eller BOM ikke løser varselet, bruk en målrettet constraint. Delte regler ligger i `kotlin-conventions.gradle.kts` under `build-logic/src/main/kotlin/`. Modulspesifikke regler ligger i byggfila til modulen. Ikke utvid en regel til andre moduler eller konfigurasjoner.

Bruk eksisterende avgrensning som mønster: Jackson-BOM-en gjelder `:libs:log`, og ktlint-regelen for Logback gjelder `ktlint`-konfigurasjonen. Logback-aliaset brukes også utenfor ktlint, så en katalogendring krever kontroll av begge bruksområdene. Ikke flytt reglene som del av en versjonsoppdatering.

Bekreft at kandidatversjonen finnes i Maven-repositoryet prosjektet faktisk bruker. Verifiser konkret POM eller Gradle-metadata, og oppgi lenke uten innloggingsinformasjon. Bekreft så hva Gradle velger, og sjekk valgt versjon mot relevante advisories. Ikke gjett en versjon eller bytt pakkekilde for å fullføre kontrollen.

Begrunn nye eller endrede constraints med `because(...)`: varsel-ID, sårbart intervall, kilde og vilkår for fjerning. Ikke endre auth- eller forretningskode, CI, Docker, Nais, Gradle-versjonen eller JDK-versjonen. Hvis rettingen krever en større migrering, rapporter varselet som blokkert og fortsett med uavhengige rettinger. Ikke slå av dependency locking eller dependency verification hvis repoet bruker det.

## 5. Vurder om eksisterende sikkerhetsregler for Gradle kan fjernes

Gjør dette også når den åpne varsellisten er tom. Bruk grafen etter eventuelle rettinger som referanse. For en vanlig prosjektconstraint kan scriptet beregne grafen uten constrainten, uten å endre byggfila. Velg samme konfigurasjoner som i referansen, og prøv én pakke i ett eierprosjekt om gangen:

```sh
./gradlew --no-configuration-cache --console=plain \
  -I .github/skills/gradle-sarbarheter/scripts/dependency-audit.init.gradle \
  -PvulnerabilityAuditOutput=SESSION/without-constraint.json \
  -PvulnerabilityAuditConfigurations=:libs:beregning:testRuntimeClasspath \
  -PvulnerabilityAuditDropConstraint=GROUP:ARTIFACT \
  -PvulnerabilityAuditConstraintProject=:libs:beregning \
  vulnerabilityAuditGraph
```

`GROUP:ARTIFACT` er Maven-koordinaten uten versjon. Bruk prosjektet der constrainten gjelder, ikke nødvendigvis fila som deklarerer den. En regel i convention-pluginen kan gjelde flere prosjekter. Sjekk `removedConstraints` i JSON: scriptet kan fjerne flere deklarasjoner for samme pakke i det valgte prosjektet. Hvis forsøket ikke isolerer endringen du vil gjøre, prøv den konkrete endringen i en tillatt, isolert kopi av samme kildetilstand.

Et forsøk i én modul er ikke bevis for alle moduler som bruker `kotlin-conventions`. Kontroller grafene for alle berørte konsumenter før du fjerner en delt constraint.

Scriptet kan ikke fjerne Jackson-BOM-en, constraints på byggeclasspathen eller constraints fra en ekstern plattform. Prøv eventuelle lokale deklarasjoner separat i en tillatt, isolert kopi. Behold regelen og rapporter kontrollen som uavklart hvis du ikke kan verifisere endringen uten å berøre brukerens arbeid.

Sammenlign hele grafen for de samme konfigurasjonene med og uten regelen. Kontroller den opprinnelige advisoryen og alle nye eller endrede modulversjoner. Behold regelen hvis grafen er ufullstendig, det finnes nye sårbarhetstreff, eller regelen fortsatt trengs for kompatibilitet, alignment eller et tilsiktet minimumskrav. Samme versjon etter fjerning er ikke nok hvis en låsefil holder den på plass. Ikke start en ny retting for å få fjernet en regel.

Fjern bare regler som består kontrollene. Oppdater referansen etter hver fjerning og sjekk alle endringene samlet. Slett et katalogalias bare hvis ingen moduler eller inkluderte builds fortsatt bruker det.

## 6. Verifiser og rapporter Gradle-funn

- Beregn endelig graf for alle berørte konfigurasjoner. Sammenlign med utgangspunktet og sjekk alle nye eller endrede modulversjoner mot advisory-kilden. Ikke vent på at Dependabot oppdateres etter lokal retting.
- Ved Gradle-endringer: kjør `build` for alle berørte Kotlin-moduler, med test og ktlint. Bruk `-x ktlintFormat`, slik CI gjør, for å unngå å omskrive kildefiler. Kjør `./gradlew :build-logic:test` separat hvis `build-logic` berøres. Ta med alle berørte konsumenter ved delte endringer, også når diffen er ustaget.
- Skill mellom feil som fantes før endringen og nye feil. Manglende tester eller ufullstendige oppslag skal ikke rapporteres som fullført verifikasjon. Hvis du ikke endrer filer, trenger du ikke kjøre et fullt bygg.
- Sjekk endelig diff, staged diff og nye filer. Fjern bare eventuelle utilsiktede endringer du selv har gjort. La rettingene være ustaget.

Rapporter antall åpne varsler innenfor oppdraget, eller at listen ikke er kontrollert. Oppgi utførte tiltak og verifikasjonsstatus. Bruk én rad per behandlet pakke, varsel eller sikkerhetsregel, også for regler som beholdes:

| Pakke, varsel eller regel | Valgt før | Valgt etter | Tiltak og begrunnelse | Versjonskilde | Status |
|---|---|---|---|---|---|
| Maven-koordinat, varsellenke og CVE/GHSA der det finnes | Faktisk valgt versjon | Faktisk valgt versjon | Hva som er endret eller beholdt, og hvorfor | Lenke til konkret versjon i Maven-repositoryet | Verifisert, delvis verifisert, blokkert eller ikke kontrollert |

Oppgi konfigurasjonsnavn når valgte versjoner varierer. List kjørte kommandoer, resultat, kilde, tidspunkt og manglende dekning. Bruk «Ingen tiltak» når varslene er kontrollert og ingen endringer trengs. Ikke opprett en rapportfil i repoet.

## 7. Rett Dependabot-varsler og rydd opp i overrides for frontend

Bruk bare Dependabot som kilde til sårbarhetsfunn. Ikke kjør `pnpm audit` eller en annen skanner. Bruk åpne varsler fra steg 2 for nye rettinger. Vurder eksisterende sikkerhetsoverrides også når det ikke finnes åpne varsler. Hvis den åpne listen ikke kunne hentes fullstendig, ikke fjern overrides.

1. Filtrer på `npm` og varselets manifeststi. Ta klienten (`apps/lab/frontend`) først. Fullfør retting, opprydding og verifikasjon der, eller rapporter hva som er blokkert, før du går videre til serveren (`apps/lab/frontend/server`). Hvis oppdraget er avgrenset til ett prosjekt, sjekk bare det. Prosjektene har hver sin `package.json`, `pnpm-lock.yaml` og `pnpm-workspace.yaml`. Gjør endringen i prosjektet som eier varselet eller overriden.
2. Sjekk `engines.node` og `packageManager` i prosjektets `package.json` mot `node --version` og `pnpm --version` før du installerer eller oppdaterer noe. Bruk den oppgitte pnpm-versjonen. Stopp hvis versjonene ikke passer eller en nødvendig låsefil mangler. Behold registry-oppsettet og prosjektets regler for `minimumReleaseAge` og installasjonsskript.
3. Finn alle valgte versjoner av pakken i prosjektets låsefil. Bruk `pnpm why <pakke>` for å se hvilke avhengigheter som trekker den inn. Sammenlign de valgte versjonene med intervallet i varselet etter npm sine SemVer-regler. Hvis ingen valgte versjoner treffes, rapporter at låsefila allerede unngår det sårbare intervallet. Hvis en sikkerhetsoverride gjelder pakken, sjekk om den fortsatt trengs.
4. Velg minste stabile patch- eller minor-versjon som løser varselet. Oppgrader først den direkte avhengigheten eller pakken som trekker inn den sårbare avhengigheten. Hvis det ikke løser varselet, bruk en målrettet override i prosjektets `pnpm-workspace.yaml`. Knytt en ny eller endret override til CVE/GHSA og angi når den kan fjernes. Bekreft kandidatversjonen med `pnpm view <pakke>@<versjon> version` mot prosjektets registry. Rapporter større migreringer som blokkert.
5. Når du rydder opp i en eksisterende sikkerhetsoverride, finn de relevante Dependabot-varslene for pakken og prosjektet. Hvis det opprinnelige varselet er lukket som rettet, hent det med samme paginerte kommando som i steg 2, men med `state=fixed`, og filtrer på pakke og manifeststi. Bruk intervallene i både åpne og rettede varsler. Et tomt søkeresultat eller et avvist varsel er ikke bevis på at regelen kan fjernes. Behold regelen og rapporter «ikke kontrollert» hvis du ikke kan fastslå hvilke varsler den dekker.
6. Prøv først å fjerne alle sikkerhetsoverrides med kjente Dependabot-intervaller i prosjektet samlet. La overrides med andre formål eller manglende datagrunnlag stå. Beregn låsefila på nytt med `pnpm install --lockfile-only`, og sammenlign alle valgte versjoner før og etter. Behold fjerningene bare hvis avhengighetskjeden uten dem velger versjoner utenfor de relevante sårbare intervallene, og ingen andre kjente Dependabot-varsler blir aktuelle. At gammel låsing holder en tidligere overstyrt versjon på plass, er ikke nok. Hvis forsøket ikke består kontrollene, reverser bare endringene fra forsøket og prøv mindre grupper eller én override om gangen. Ikke slett låsefila eller endre andre versjoner for å få forsøket til å passere.
7. Ved endringer, oppdater låsefila med pnpm, ikke for hånd. Kontroller den endelige diffen og alle valgte versjoner mot de relevante varslene. Kjør `pnpm install --frozen-lockfile` i det endrede prosjektet. For klienten, kjør `pnpm run build`, `pnpm run vitest run`, `pnpm run biome:check` og `pnpm run stylelint:check`. For serveren, kjør `pnpm run build`. Rapporter kontroller som ikke kunne kjøres.
8. Oppgi antall åpne frontendvarsler, prosjekt, varsellenke, valgt versjon før og etter, hvilke overrides du fjernet eller beholdt, og hvilke kontroller som passerte. Ikke endre varsler i GitHub, og ikke vent på at Dependabot skal oppdatere status for å rapportere den lokale verifikasjonen.
