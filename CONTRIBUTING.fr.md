# Contribuer à Network Utilities Checker (NTP DIG PING MORE)

> 🇬🇧 **English version:** [CONTRIBUTING.md](./CONTRIBUTING.md)  
> 📖 **Site de documentation :** [mobilutils.github.io/ntp-dig-ping-more](https://mobilutils.github.io/ntp-dig-ping-more/fr/)

Merci de votre intérêt pour **Network Utilities Checker** (`io.github.mobilutils.ntp_dig_ping_more`) ! Que vous souhaitiez signaler un bug, améliorer la documentation, ajouter une option de diagnostic ou développer une nouvelle fonctionnalité, ce guide décrit notre fonctionnement afin que vos contributions puissent être intégrées dans les meilleures conditions.

---

## Sommaire

- [Comment contribuer & politique d'Issues](#comment-contribuer--politique-dissues)
- [Principes fondamentaux du projet](#principes-fondamentaux-du-projet)
- [Configuration de l'environnement de développement](#configuration-de-lenvironnement-de-développement)
- [Branches, Commits & Pull Requests](#branches-commits--pull-requests)
- [Architecture & conventions de code](#architecture--conventions-de-code)
- [Compatibilité API, Lint & Tests](#compatibilité-api-lint--tests)
- [Localisation bilingue (EN / FR) & parité MDM](#localisation-bilingue-en--fr--parité-mdm)
- [Pipeline de documentation (`docs/`)](#pipeline-de-documentation-docs)
- [Contributions assistées par IA](#contributions-assistées-par-ia)
- [Processus de Release (Mainteneurs)](#processus-de-release-mainteneurs)

---

## Comment contribuer & politique d'Issues

- **Signalements de bugs & correctifs ciblés :** Vous pouvez ouvrir directement une Pull Request pour un correctif de bug clair, une correction de test/lint ou une amélioration documentaire. Lorsque vous ouvrez un ticket sur [GitHub Issues](https://github.com/mobilutils/ntp-dig-ping-more/issues), précisez la version d'Android (niveau d'API), le modèle d'appareil, la version de l'application, les étapes de reproduction et, si pertinent, un export de journaux anonymisés depuis **...Plus → Journaux** (`App Logs`) ou **Paramètres → Diagnostics et journaux**.
- **Nouvelles fonctionnalités & évolutions UX/CLI :** Merci d'**ouvrir une Issue au préalable** afin de valider le périmètre avant tout développement conséquent — en particulier pour l'ajout d'un nouvel écran, d'une pseudo-commande ou option **Actions en Lots** (`Bulk Actions`), d'une permission Android ou d'une clé de configuration managée **MDM**.
- **Problèmes de sécurité :** Merci de ne **pas** signaler de vulnérabilité dans une Issue GitHub publique. Envoyez un signalement privé par e-mail à [ntp-dig-ping-more@googlegroups.com](mailto:ntp-dig-ping-more@googlegroups.com) en précisant la version concernée, les étapes de reproduction et l'impact afin que nous puissions corriger le problème avant divulgation.

---

## Principes fondamentaux du projet

Toute modification doit respecter les garanties attendues par nos utilisateurs et les administrateurs IT en entreprise :

1. **100 % côté client & respect absolu de la vie privée :** Aucun serveur backend propriétaire, aucune télémétrie, aucun SDK tiers de publicité, d'analytics ou de rapport de crash. L'historique des requêtes, les paramètres, les préréglages (*Presets*) et les journaux restent strictement stockés en local sur l'appareil.
2. **Permissions minimales & dégradation élégante :** N'ajoutez jamais de permission de localisation ou intrusive. Les permissions optionnelles au runtime (`READ_PHONE_STATE`) ne doivent jamais bloquer l'interface en cas de refus.
3. **Compatibilité API 26+ (`minSdk = 26`, `targetSdk = 37`) :** L'application fonctionne d'Android 8.0 jusqu'à Android 16+, y compris sur terminaux durcis d'entreprise et profils professionnels (*Android Enterprise Work Profile*). Protégez systématiquement tout appel introduit à partir d'API 28 / 29 / 33 par une vérification explicite de `Build.VERSION.SDK_INT`.
4. **Cohérence Entreprise & Automatisation :** Les écrans interactifs, les **Préréglages** (*Presets*), les pseudo-commandes JSON **Actions en Lots** (*Bulk Actions*) et la **Configuration managée MDM** (`app_restrictions.xml`) forment un tout cohérent. Lors de l'ajout d'une option réseau globale ou d'outil, évaluez sa prise en charge dans Bulk Actions et MDM.
5. **Anonymisation des journaux :** Toute trace écrite dans `AppLogger` ou exportée via `LogExporter` doit préserver le masquage automatique des secrets (`Authorization`, `Proxy-Authorization`, `Cookie`, `Set-Cookie`, `X-Api-Key`, `X-Auth-Token`, identifiants dans les URL) et exclure les identifiants matériels (IMEI/ICCID/numéro de série).

---

## Configuration de l'environnement de développement

### Prérequis

- **Android Studio** (Hedgehog 2023.1.1 ou plus récent ; dernière version stable recommandée)
- **JDK 17** (`compileOptions` cible Java 17 ; la CI utilise Temurin JDK 17)
- **Android SDK** (`compileSdk = 37` / `buildTools = 36.0.0` ; émulateur ou appareil physique sous API 26+)
- **Node.js 22+** & npm (requis uniquement pour éditer ou compiler la documentation Nextra dans `docs/`)

### Commandes Gradle principales

```bash
# Compiler l'APK de debug (génère un suffixe de version "-dev")
./gradlew assembleDebug

# Compiler et installer l'APK de debug sur un appareil ou émulateur connecté
./gradlew installDebug

# Exécuter Android Lint (aucune erreur NewApi ou bloquante tolérée)
./gradlew :app:lintDebug

# Exécuter toute la suite de tests unitaires JVM
./gradlew test

# Exécuter une classe de test unitaire précise
./gradlew testDebugUnitTest --tests "io.github.mobilutils.ntp_dig_ping_more.deviceinfo.SystemInfoRepositoryTest"

# Générer le rapport de couverture JaCoCo (HTML + XML)
./gradlew jacocoUnitTestReport

# Exécuter les tests UI instrumentés Compose (nécessite un appareil/émulateur déverrouillé)
./gradlew connectedDebugAndroidTest
```

> **Note sur la signature Release :** Les fichiers `app/signing.properties` et `.keystore/my-release.keystore` sont ignorés par Git et servent uniquement aux builds `release` signés en local (la CI compile en non-signé puis signe via les GitHub Secrets). Les builds `debug` fonctionnent immédiatement sans eux.

---

## Branches, Commits & Pull Requests

### Nommage des branches

Créez une branche dédiée à partir de `main` en utilisant l'un de nos préfixes habituels (avec le numéro d'issue lorsque applicable) :

- `feat/<slug-court>-issue-<N>` — nouvelle fonctionnalité ou amélioration (ex. `feat/custom-dns-server-issue-195`)
- `fix/<slug-court>-issue-<N>` — correction de bug (ex. `fix/private-dns-api-28-guard-issue-209`)
- `docs/<slug-court>` ou `ghpages/<slug-court>` — documentation (attention : pousser une branche `docs/*` ou `ghpages/*` sur `origin` lorsque `docs/**` ou `scripts/config-files_bulk-actions/**` change compile, vérifie les liens **et déploie directement** sur GitHub Pages ; un push sur `main` ne redéploie pas automatiquement Pages, mais `workflow_dispatch` est disponible)
- `ci/<slug-court>`, `chore/<slug-court>`, `test/<slug-court>` — pipelines CI, scripts d'outillage ou améliorations des tests

### Messages de commit

Nous utilisons le format **Conventional Commits** en anglais, concis et à l'impératif, en référençant l'issue concernée :

```text
feat(settings): add custom DNS enable/disable toggle and MDM parity (closes #205)
fix(deviceinfo): guard Private DNS API 28+ call in SystemInfoRepository (closes #209)
test(androidTest): fix selector collisions and debounce wait in connected UI tests
docs(release-notes): add PR #230 link to v3.95.md
ci(docs): trigger GitHub Pages deploy on docs/* branches
```

### Checklist avant Pull Request

Avant de soumettre ou fusionner une Pull Request vers `main`, vérifiez que :

- [ ] `./gradlew assembleDebug :app:lintDebug test` passe intégralement sans erreur.
- [ ] Si l'interface Compose, la navigation ou la gestion d'état d'un écran a changé, `./gradlew connectedDebugAndroidTest` passe sur émulateur ou appareil physique.
- [ ] Les fichiers de chaînes anglais (`values/strings.xml`) **et** français (`values-fr/strings.xml`) sont tous deux mis à jour pour tout texte visible par l'utilisateur.
- [ ] La documentation impactée (`README.md`, `docs/pages/en/`, `docs/pages/fr/`, ainsi que `docs/public/presets.schema.json` ou `docs/data/*.json` si les préréglages ou les commandes/exemples Bulk Actions évoluent) est à jour et `npm --prefix docs run check` réussit.
- [ ] La description de la PR lie l'issue correspondante (`Closes #NNN`), résume **ce qui** change et **pourquoi**, et précise les vérifications effectuées.

---

## Architecture & conventions de code

- **Style Kotlin :** `kotlin.code.style=official` (défini dans `gradle.properties`), **indentation à 4 espaces** (pas de tabulations), encodage UTF-8, fins de lignes LF (`\n`).
- **Gestion des dépendances :** Déclarez toutes les versions de bibliothèques et plugins dans [`gradle/libs.versions.toml`](./gradle/libs.versions.toml). Nous n'utilisons pas Hilt/Dagger ; les ViewModels reçoivent leurs dépendances par constructeur (avec valeurs par défaut ou `ViewModelProvider.Factory`), ce qui facilite les tests unitaires directs.
- **Découpage MVVM par fonctionnalité :** Chaque outil suit la même organisation :
  - `*Screen.kt` — Interface Jetpack Compose / Material 3 observant l'état du ViewModel.
  - `*ViewModel.kt` — Expose un `StateFlow<*UiState>` (états scellés `Idle`, `Loading`, `Success`, `Error`), émet les messages destinés à l'UI via `UiText` (`UiText.Res`, `UiText.Plain`, `UiText.Joined`) sans conserver de `Context` Android, suit les `Job`s coroutines et les annule proprement dans `onCleared()` ou lors d'un arrêt manuel.
  - `*Repository.kt` — Exécute toutes les entrées/sorties réseau, sockets, processus ou fichiers sur `Dispatchers.IO`.
  - `*HistoryStore.kt` — Persiste l'historique récent via AndroidX Preferences `DataStore` en préservant la rétrocompatibilité des formats existants.
- **Briques réseau et diagnostic partagées :**
  - **DNS & famille IP :** Passez par `DnsResolutionHelper` / `dnsjava` (`SimpleResolver`) afin que la **résolution DNS IPv4 / IPv6** (`NoAaaaRecordException` en l'absence d'enregistrement `AAAA`) et le **Serveur DNS personnalisé** (`--dns-server` > `"dns-server"` Bulk > `dns_server` Paramètres > DNS système, avec échec explicite sans repli silencieux) se comportent de manière uniforme sur tous les outils.
  - **Proxy PAC :** Les outils HTTP/TLS compatibles PAC évaluent les scripts via `ProxyResolver` et `AndroidXJsEngine` (`androidx.javascriptengine`), et journalisent via `ProxyPacLogger` (`LogCategory.PROXY`).
  - **Journalisation structurée & masquage des secrets :** Tracez les événements et erreurs significatifs dans `AppLogger` avec la catégorie (`LogCategory`) et le niveau (`LogLevel`) appropriés, et centralisez le nettoyage des en-têtes/URL sensibles via `SensitiveHeaderHelper`.
  - **Préréglages & schéma JSON (`presets/`) :** Lors de l'ajout d'options d'outils ou de l'évolution des champs de préréglages/environnements, maintenez synchronisés `PresetModels`, `PresetJsonCodec`, `BulkPresetExpander` (`--preset <id>`), `docs/public/presets.schema.json` et `docs/public/sample-presets.json` avec migration JSON rétrocompatible.
  - **Priorité des délais d'expiration (Timeouts) :** Respectez systématiquement l'ordre `option -t par commande` > `"timeout"` global JSON Bulk > `délai des Paramètres de l'application` (`30s` par défaut).

---

## Compatibilité API, Lint & Tests

### Compatibilité `minSdk 26` & Stockage Android 13+

- **Protéger les appels SDK récents :** Tout appel non protégé à une API introduite sur Android 9+ (API 28+, comme `LinkProperties.getPrivateDnsServerName()`) fait échouer `:app:lintDebug` (`NewApi`) et provoque une `NoSuchMethodError` (non interceptée par `catch (e: Exception)`) sur Android 8.0/8.1. Extrayez une fonction d'aide testable acceptant `sdkInt: Int = Build.VERSION.SDK_INT` et couvrez les paliers d'API (ex. 26, 27, 28, 29+) en tests unitaires.
- **Stockage restreint & automatisation ADB (API 33+) :** À partir d'Android 13, `READ_EXTERNAL_STORAGE` n'est plus accordable et les URI `file:///sdcard/...` échouent avec `EACCES`. Les imports/exports interactifs passent par **SAF** ou `FileProvider` (`cacheDir/exports/`). En automatisation ADB headless, poussez/récupérez les fichiers dans le répertoire privé de l'application via `run-as io.github.mobilutils.ntp_dig_ping_more` et passez l'extra booléen avec `--ez auto_run true` (jamais `--es`).

### Tests unitaires (`app/src/test/`)

- Chaque correctif ou nouvelle fonctionnalité doit être accompagné de tests unitaires couvrant les cas nominaux, les cas limites et les chemins d'erreur.
- Utilisez **JUnit 4**, **MockK** (`mockk(relaxed = true)`) et **Kotlin Coroutines Test** (`runTest`, `StandardTestDispatcher`, `advanceUntilIdle()`).
- Structurez chaque classe de test selon le cycle `@Before` initialisation → `@Test` scénarios → `@After` nettoyage.

### Tests UI instrumentés (`app/src/androidTest/`)

- Écrivez des sélecteurs Compose robustes qui n'entrent pas en collision avec l'historique existant sur un appareil physique, et tenez compte des délais de *debounce* coroutines sur les champs de recherche/filtrage.
- Notez que `ScreenshotCaptureAndroidTest` est exclu par défaut de `./gradlew connectedDebugAndroidTest`, sauf si `-Pandroid.testInstrumentationRunnerArguments.captureScreenshots=true` est explicitement passé. Lorsqu'un changement d'UI modifie un écran documenté, régénérez les captures EN/FR et Play Store (en mode démo System UI) via `./scripts/CAPTURE-SCREENSHOTS.sh` (`--lang fr`, `--only <filtre>`, `--playstore-only`).

---

## Localisation bilingue (EN / FR) & parité MDM

- **Chaînes de l'application :** L'interface prend en charge `Système par défaut` (`System default`), `English` et `Français`. Dès que vous ajoutez ou modifiez un texte affiché à l'utilisateur, mettez à jour **simultanément** :
  - [`app/src/main/res/values/strings.xml`](./app/src/main/res/values/strings.xml) (Anglais)
  - [`app/src/main/res/values-fr/strings.xml`](./app/src/main/res/values-fr/strings.xml) (Français — pensez à échapper les apostrophes avec `\'` dans les fichiers XML Android)
- **Configuration managée MDM :** Lors de l'ajout ou de la modification d'une restriction MDM :
  1. Mettez à jour [`app/src/main/res/xml/app_restrictions.xml`](./app/src/main/res/xml/app_restrictions.xml) ainsi que ses libellés traduits.
  2. Câblez la lecture et la réception dynamique dans `ManagedConfigRepository` et l'écran d'inspection `ShowMDMConfigurationsScreen`.
  3. Ajoutez ou adaptez les tests unitaires vérifiant le schéma MDM et l'application des valeurs par défaut.
  4. Synchronisez les tableaux des clés MDM dans `README.md` et `docs/pages/en/` (`mdm-managed-configuration-explained.mdx` et `developers/managed-configuration-mdm.mdx`).

---

## Pipeline de documentation (`docs/`)

Le site de documentation est propulsé par **Nextra 2 / Next.js 14** (`docs/`) et déployé sur GitHub Pages. L'ensemble des règles éditoriales est détaillé dans [`docs/README.md`](./docs/README.md) ; retenez particulièrement :

1. **Nommage & titres :** Utilisez uniquement des slugs en **kebab-case** (sans espaces ni parenthèses), renseignez le frontmatter `title` et `description` sur chaque page `.mdx` (en français dans `pages/fr/`), et n'ajoutez pas de préfixes numérotés aux titres (`## Nom de section`, jamais `## 1. Nom de section`) afin de garder des ancres stables.
2. **Parité EN / FR & séparation de l'architecture interne :**
   - Les pages destinées aux utilisateurs et contributeurs généraux (`getting-started`, `available-features/*`, `bulk-actions/*`, `privacy-policy`, `contributing`) existent dans `docs/pages/en/` et `docs/pages/fr/` avec les mêmes slugs.
   - Les détails d'implémentation interne, noms de classes/méthodes Kotlin et diagrammes d'appels sont réservés **exclusivement** à `docs/pages/en/developers/` (section volontairement en anglais uniquement). N'incluez pas d'identifiants Kotlin en dehors de `developers/`.
3. **Fichiers et blocs générés :** Ne modifiez jamais manuellement `docs/locales.ts`, `docs/pages/en/bulk-actions/cheat-sheet.mdx`, ni les zones comprises entre `{/* BEGIN GENERATED: ... */}` et `{/* END GENERATED: ... */}`. Modifiez `docs/data/pseudo-commands.json`, `docs/data/sample-files.json` ou `scripts/config-files_bulk-actions/*.json` puis lancez `npm --prefix docs run gen`.
4. **Validation locale avant push :**
   ```bash
   npm --prefix docs ci
   npm --prefix docs run gen
   npm --prefix docs run check
   BASE_PATH=/ntp-dig-ping-more npm --prefix docs run build
   ```
   *(Astuce : après l'ajout ou le renommage d'une entrée dans `_meta.js`, supprimez le cache `rm -rf docs/.next` avant de recompiler si la barre latérale locale n'affiche pas la nouvelle page.)*
   La CI exécute également `linkinator` sur les exports `/en/` et `/fr/` pour détecter tout lien cassé ou toute clé `_meta.js` orpheline.

---

## Contributions assistées par IA

L'utilisation réfléchie d'assistants de programmation IA est la bienvenue (comme mentionné dans les remerciements du `README.md`), à condition que la relecture et le jugement technique humains restent systématiques :

- **Relecture humaine obligatoire :** Relisez, comprenez et vérifiez chaque ligne de code, de test et de documentation avant d'ouvrir une PR. Ne soumettez jamais d'options, d'API ou de comportements inventés ou non vérifiés.
- **Documentation factuelle :** La documentation et les notes de version ne doivent décrire **que** ce qui est réellement implémenté et vérifiable dans le diff.
- **Exécution effective des contrôles :** Vérifiez localement que `./gradlew assembleDebug :app:lintDebug test` (et `npm --prefix docs run check` en cas de changement documentaire) passent réellement.
- **Périmètre maîtrisé :** Gardez des PR ciblées, propres et exemptes de reformatages hors sujet ou de fichiers temporaires.

---

## Processus de Release (Mainteneurs)

Les publications sont automatisées via `.github/workflows/release-build-and-sign-apk-aab.yml` :

1. Incrémentez `versionCode` (+1) et mettez à jour `versionName` dans [`app/build.gradle.kts`](./app/build.gradle.kts) (ainsi que les mentions de version dans `README.md` si pertinent).
2. Copiez [`release-notes/TEMPLATE.md`](./release-notes/TEMPLATE.md) vers `release-notes/vX.YY.md`. Inspectez tous les commits et PR depuis le tag précédent avec :
   ```bash
   git describe --tags --abbrev=0 HEAD^
   ```
   *(Attention : les tags suivent le format `v2.9`, `v3.0`, `v3.89`, `v3.95` et non un SemVer strict à 3 segments — utilisez toujours `git describe`, jamais un tri alphabétique des tags.)*
3. Respectez les consignes de `release-notes/TEMPLATE.md` : anglais factuel et concis, aucun emoji dans les titres, liste récapitulative à l'impératif avec liens PR/issues (`[#230](...)`), et mention explicite de tout changement de `minSdk`/`targetSdk`, de permissions ou de comportement.
4. Intégrez l'incrément de version et `release-notes/vX.YY.md` dans la PR de release (ou de fonctionnalité/correctif) — en renseignant le lien `[#NNN](...)` dans `release-notes/vX.YY.md` une fois le numéro de PR attribué — fusionnez dans `main`, puis poussez le tag correspondant :
   ```bash
   git tag vX.YY && git push origin vX.YY
   ```
   GitHub Actions compile et signe `release-signed.apk` et `release-signed.aab` nativement via AGP à partir des variables d'environnement `RELEASE_*` alimentées par les secrets du dépôt (`KEYSTORE_BASE64`, `KEY_STORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`), puis publie la GitHub Release à partir de `release-notes/vX.YY.md`. Ne réécrivez et ne recréez jamais un tag déjà publié.
