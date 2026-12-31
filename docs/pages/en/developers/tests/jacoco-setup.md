---
title: JaCoCo Setup
description: JaCoCo unit and instrumented test coverage configuration, Gradle tasks, and HTML/XML report generation
---

# JaCoCo Code Coverage Setup Guide

## Overview
This project uses JaCoCo (Java Code Coverage) to measure test coverage for unit tests and instrumented tests.

## Setup Completed

### 1. Plugin Configuration
Added JaCoCo plugin to `app/build.gradle.kts`:
```kotlin
plugins {
    jacoco
}

jacoco {
    toolVersion = "0.8.12"
}
```

### 2. Build Type Configuration
Enabled coverage in debug build type:
```kotlin
buildTypes {
    debug {
        enableUnitTestCoverage = true
        enableAndroidTestCoverage = true
    }
}
```

### 3. Memory Configuration
Increased heap size in `gradle.properties`:
```properties
org.gradle.jvmargs=-Xmx4096m -Dfile.encoding=UTF-8
org.gradle.parallel=false
```

Increased test heap in `app/build.gradle.kts`:
```kotlin
tasks.withType<Test> {
    maxHeapSize = "2g"
    jvmArgs("-XX:+UseG1GC")
}
```

## Available Tasks

### Run Unit Tests with Coverage Report
```bash
./gradlew jacocoUnitTestReport
```
This will:
1. Run all unit tests with coverage instrumentation
2. Generate HTML report at: `app/build/reports/jacoco/jacocoUnitTestReport/html/index.html`
3. Generate XML report at: `app/build/reports/jacoco/jacocoUnitTestReport/jacocoUnitTestReport.xml`

### Run Tests Only (Without Report)
```bash
./gradlew testDebugUnitTest
```

### Run Specific Test Class
```bash
./gradlew testDebugUnitTest --tests "io.github.mobilutils.ntp_dig_ping_more.DigViewModelTest"
```

## Viewing Reports

After running `./gradlew jacocoUnitTestReport`, open the HTML report:

```bash
# macOS
open app/build/reports/jacoco/jacocoUnitTestReport/html/index.html

# Linux
xdg-open app/build/reports/jacoco/jacocoUnitTestReport/html/index.html
```

The report shows:
- **Line Coverage**: Which lines of code were executed
- **Branch Coverage**: Which conditional branches were taken
- **Method Coverage**: Which methods were called
- **Class Coverage**: Which classes were loaded and tested

## Coverage Exclusions

The following are automatically excluded from coverage reports:
- Android generated code (R.class, BuildConfig, Manifest)
- Dagger/Hilt generated code
- Lambda classes
- Compose generated code (ComposableSingletons)

## CI/CD Integration

### GitHub Actions Example
```yaml
- name: Run Tests with Coverage
  run: ./gradlew jacocoUnitTestReport

- name: Upload Coverage Report
  uses: actions/upload-artifact@v4
  with:
    name: coverage-report
    path: app/build/reports/jacoco/jacocoUnitTestReport/html/

- name: Upload Coverage to Codecov
  uses: codecov/codecov-action@v4
  with:
    file: app/build/reports/jacoco/jacocoUnitTestReport/jacocoUnitTestReport.xml
    flags: unittests
```

## Coverage Thresholds (Optional)

You can enforce minimum coverage thresholds by adding to `app/build.gradle.kts`:

```kotlin
tasks.jacocoUnitTestReport {
    violationRules {
        rule {
            limit {
                minimum = "0.60".toBigDecimal() // 60% minimum coverage
            }
        }
        rule {
            element = "CLASS"
            limit {
                minimum = "0.50".toBigDecimal() // 50% per class
            }
            excludes = listOf(
                "**/*Activity*",
                "**/*Composable*"
            )
        }
    }
}
```

## Troubleshooting

### OutOfMemoryError
If tests fail with OutOfMemoryError:
1. Increase heap in `gradle.properties`: `org.gradle.jvmargs=-Xmx4096m`
2. Increase test heap in `app/build.gradle.kts`: `maxHeapSize = "2g"`
3. Stop Gradle daemon: `./gradlew --stop`
4. Run with `--no-daemon`: `./gradlew jacocoUnitTestReport --no-daemon`

### No Coverage Data
If report shows 0% coverage:
1. Ensure `enableUnitTestCoverage = true` in build type
2. Clean and rebuild: `./gradlew clean testDebugUnitTest jacocoUnitTestReport`
3. Check execution data exists: `ls app/build/outputs/unit_test_code_coverage/debugUnitTest/`

### Coverage Missing for Specific Classes
Check the exclusion filters in the JaCoCoReport task. Classes matching exclusion patterns won't be included.

## Best Practices

1. **Run coverage on clean builds**: `./gradlew clean jacocoUnitTestReport`
2. **Check HTML reports**: More readable than XML
3. **Focus on new code**: Ensure new code has adequate test coverage
4. **Set realistic thresholds**: Start with 60-70%, increase over time
5. **Exclude generated code**: Don't count auto-generated code in coverage
6. **Combine with quality gates**: Use coverage as one metric, not the only one

## Current Coverage Status

As of v4.15 (`versionCode 102`):
- **Total Unit Tests**: 930 unit tests across 73 test files (including `PingViewModelLifecycleTest` and `PingViewModelStatsTest`)
- **Instrumented Tests**: 71 `@Test` methods across 17 `androidTest` files (including Compose UI tests and `AndroidXJsEngineInstrumentedTest`)
- **ViewModels Tested**: All ViewModels have unit test coverage (NTP, DIG, Ping, Traceroute, Port Scanner, LAN Scanner, Google Time Sync, HTTPS Cert, Curl, Device Info, More Tools, Settings, Show MDM Configurations, App Logs, Bulk Actions, and Preset Management)

### Coverage by Module
- **ViewModels & State Management**: Broad unit test coverage (state transitions, validation, error handling, coroutine cancellation, rotation/lifecycle)
- **Repositories, Parsers & Helpers**: Covered across DNS/IPv4/IPv6, NTP, Ping, Traceroute, Port/LAN Scan, TLS/HTTPS Cert, Curl, Proxy PAC, Bulk Actions, Presets, Logging/Export, and MDM
- **History Stores**: Covered via `JsonHistoryStoreTest`, `HistoryStoreParsingTest`, and `HistorySettingsSyncTest`
- **UI Components & Accessibility**: Covered via 17 instrumented test files under `app/src/androidTest/`

## Next Steps

1. Set up automated coverage gates in CI
2. Integrate with Codecov or a similar service for coverage tracking
3. Track coverage trends over time for new modules and refactors

## References

- [JaCoCo Official Documentation](https://www.jacoco.org/jacoco/trunk/doc/index.html)
- [Android Code Coverage Guide](https://developer.android.com/studio/test/command-line#run-tests-gradle)
- [Gradle JaCoCo Plugin](https://docs.gradle.org/current/userguide/jacoco_plugin.html)
