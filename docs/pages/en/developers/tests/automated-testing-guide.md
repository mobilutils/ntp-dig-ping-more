---
title: Automated Testing Guide
description: Comprehensive unit and instrumented test suites across diagnostics, Bulk Actions, Presets, Proxy PAC, logging, MDM, and Compose UI.
---

# Automated Testing Guide

This project maintains **930 JVM unit tests across 73 test files** (`app/src/test/`) and **71 instrumented tests across 17 `androidTest` files** (`app/src/androidTest/`), covering business logic, ViewModels, repositories, parsers, history persistence, MDM schemas, Proxy PAC evaluation, accessibility, and Compose UI flows.

## Test Structure

### JVM Unit Tests (`app/src/test/java/io/github/mobilutils/ntp_dig_ping_more/`)

- **Diagnostic tools (ViewModels, Repositories & parsers):** `Ntp*Test`, `Dig*Test`, `DigRecordTypesRepositoryTest`, `PingRepositoryTest`, `PingViewModelLifecycleTest`, `PingViewModelStatsTest`, `Traceroute*Test`, `PortScanner*Test`, `PortSpecParserTest`, `LanScanner*Test`, `LanScannerRepositoryScanTest`, `GoogleTimeSync*Test`, `HttpsCert*Test`, `Curl*Test`, `CurlHistoryStoreTest`, `deviceinfo/DeviceInfoViewModelTest`, `deviceinfo/SystemInfoRepositoryTest`
- **Bulk Actions:** `BulkActionsCheckcertTest`, `BulkActionsCurlTest`, `BulkActionsRepositoryTest`, `BulkActionsViewModelTest`, `BulkComparisonBuilderTest`, `BulkConfigParserTest`, `BulkCsvExporterTest`, `BulkDigCommandParserTest`, `BulkIntentLaunchStoreTest`
- **Presets, Environments & Workflows (`presets/`):** `BulkPresetExpanderTest`, `EnvironmentFeatureTest`, `ManagedPresetProviderTest`, `PresetBulkCompilerTest`, `PresetHeaderEncryptionTest`, `PresetJsonCodecTest`, `PresetManagementViewModelTest`, `PresetRepositoryTest`, `PresetUiSaversTest`, `PresetWorkflowCodecAndRepoTest`, `ToolPresetViewModelsTest`
- **Networking, DNS, TLS & Proxy PAC:** `DnsResolutionHelperTest`, `HostValidatorTest`, `PacUtilsJsTest`, `ProxyPacLoggerTest`, `ProxyResolverTest`, `QuickJsEngineTest`, `SubprocessRunnerTest`, `TlsSupportProxyResolutionTest`
- **Settings, MDM, Logging & Persistence:** `SettingsViewModelTest`, `settings/AppLanguageTest`, `ShowMDMConfigurationsViewModelTest`, `MdmBulkAutoRunTrackerTest`, `MdmStartupSynchronizerTest`, `AppRestrictionsXmlSchemaTest`, `BackupRulesXmlSchemaTest`, `logging/AppLoggerTest`, `logging/AppLogsViewModelTest`, `logging/LogExporterTest`, `history/JsonHistoryStoreTest`, `HistorySettingsSyncTest`, `HistoryStoreParsingTest`
- **App shell, DI, UI helpers & parity:** `di/AppContainerTest`, `MoreToolsViewModelTest`, `SensitiveHeaderHelperTest`, `StringsParityTest`, `TopAppBarBadgeNavigationTest`, `ui/theme/SemanticColorsContrastTest`, `ui/theme/ThemeFindActivityTest`

### Instrumented & Compose UI Tests (`app/src/androidTest/java/io/github/mobilutils/ntp_dig_ping_more/`)

- `AccessibleControlsUiTest.kt`, `NestedScaffoldAndThemeUiTest.kt`, `DeviceInfoLocalizationUiTest.kt`
- `CurlScreenUiTest.kt`, `GoogleTimeSyncScreenUiTest.kt`, `HttpsCertScreenUiTest.kt`, `DigRecordTypesUiTest.kt`, `DnsFamilyUiTest.kt`, `PortScannerTimeoutBannerUiTest.kt`
- `BulkActionsIntentLifecycleUiTest.kt`, `MdmBulkActionsStartupUiTest.kt`
- `PresetManagementUiTest.kt`, `PresetSelectorUiTest.kt`, `PresetWorkflowsAndComparisonUiTest.kt`
- `AndroidXJsEngineInstrumentedTest.kt` (real WebView `JavaScriptSandbox` tests with `Assume` capability guards)
- `di/AppContainerAndroidTest.kt`, `ScreenshotCaptureAndroidTest.kt` (excluded by default unless `-Pandroid.testInstrumentationRunnerArguments.captureScreenshots=true`)

## Running Tests

### Run all unit tests

```bash
./gradlew test
```

### Run a specific test class

```bash
./gradlew test --tests "io.github.mobilutils.ntp_dig_ping_more.NtpViewModelTest"
```

### Run a specific test method

```bash
./gradlew test --tests "io.github.mobilutils.ntp_dig_ping_more.NtpViewModelTest.checkReachability handles DNS failure"
```

### Run with detailed output

```bash
./gradlew test --info
```

### Run with coverage report

```bash
./gradlew jacocoUnitTestReport
```

### Run instrumented tests (connected device or emulator)

```bash
./gradlew connectedDebugAndroidTest
```

See [Instrumented UI Tests (Connected Devices)](/en/developers/tests/instrumented-ui-tests) for emulator/device setup details.

## Testing Approach

### Pure Function Testing

Functions with no side effects or external dependencies are tested directly:

- IP conversion and port-spec parsing
- String/JSON parsing and serialization
- Status derivation, redaction, and contrast helpers

### ViewModel Testing with MockK

ViewModels are tested using MockK to mock dependencies:

```kotlin
@OptIn(ExperimentalCoroutinesApi::class)
class SimpleNtpViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var repository: NtpRepository
    private lateinit var historyStore: NtpHistoryStore
    private lateinit var viewModel: SimpleNtpViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        repository = mockk(relaxed = true)
        historyStore = mockk(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        viewModel = SimpleNtpViewModel(repository, historyStore)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }
}
```

Key patterns:

- Use `StandardTestDispatcher` for coroutine control
- Use `testDispatcher.scheduler.advanceUntilIdle()` to execute coroutines
- Mock suspend functions with `coEvery { ... } returns ...`
- Verify calls with `coVerify { ... }`
- For subprocess flows (`PingViewModelLifecycleTest`), inject a fake `processStarter` into `PingRepository` rather than mocking `Runtime.exec`

### State Testing

All ViewModels expose state via `StateFlow<UiState>` (e.g. `NtpUiState`):

```kotlin
val state = viewModel.uiState.value
assertEquals("pool.ntp.org", state.serverAddress)
assertTrue(state.result is NtpResult.Success)
```

## Testing Dependencies

Configured in `gradle/libs.versions.toml`:

```toml
[versions]
mockk = "1.13.12"
coroutinesTest = "1.8.1"
orgJson = "20240303"

[libraries]
mockk = { group = "io.mockk", name = "mockk", version.ref = "mockk" }
kotlinx-coroutines-test = { group = "org.jetbrains.kotlinx", name = "kotlinx-coroutines-test", version.ref = "coroutinesTest" }
org-json = { group = "org.json", name = "json", version.ref = "orgJson" }
```

## Best Practices

1. **Test pure functions first** — No mocking needed, fast execution
2. **Use MockK for dependencies** — Relaxed mocks reduce boilerplate
3. **Control coroutines explicitly** — Use `TestDispatcher` and `advanceUntilIdle()`
4. **Test state transitions** — Verify initial, intermediate, and final states
5. **Test error paths** — Mock failures and verify error handling
6. **Test edge cases** — Empty inputs, invalid formats, boundary conditions
7. **Keep tests isolated** — Each test should be independent
8. **Use descriptive test names** — Backtick names describe the scenario

## Adding New Tests

1. Create test file in `app/src/test/java/io/github/mobilutils/ntp_dig_ping_more/`
2. Setup mocks in `@Before` method
3. Use `runTest` coroutine scope for all async tests
4. Assert state changes using standard JUnit assertions
5. For UI flows, add Compose tests under `app/src/androidTest/`

### Example Template

```kotlin
@OptIn(ExperimentalCoroutinesApi::class)
class MyViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var viewModel: MyViewModel
    private lateinit var dependency: MyDependency

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        dependency = mockk(relaxed = true)
        viewModel = MyViewModel(dependency)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `my test description`() = runTest {
        // Arrange
        coEvery { dependency.someSuspendFunction() } returns expectedResult

        // Act
        viewModel.someMethod()
        testDispatcher.scheduler.advanceUntilIdle()

        // Assert
        val state = viewModel.uiState.value
        assertEquals(expectedResult, state.someField)
    }
}
```

## CI/CD Integration

Tests run automatically on:

- Every `./gradlew test` command
- Every `./gradlew build` command
- CI pipelines (configured in `.github/workflows/`)

```yaml
- name: Run Unit Tests
  run: ./gradlew test
```

## Next Steps

1. Measure and enforce coverage thresholds with JaCoCo (see [JaCoCo Setup Guide](/en/developers/tests/jacoco-setup))
2. Integrate coverage reporting with CI (e.g. Codecov)
3. Expand parameterized tests for edge-case input validation scenarios

## References

- [MockK Documentation](https://mockk.io/)
- [Kotlin Coroutines Test Guide](https://kotlinlang.org/docs/coroutines/test.html)
- [JUnit 4 Documentation](https://junit.org/junit4/)
- [JaCoCo Code Coverage](https://www.jacoco.org/jacoco/trunk/doc/index.html)
