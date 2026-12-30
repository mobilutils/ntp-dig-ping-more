package io.github.mobilutils.ntp_dig_ping_more

import androidx.lifecycle.ViewModel
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.github.mobilutils.ntp_dig_ping_more.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for [HttpsCertViewModel] using MockK.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HttpsCertViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var viewModel: HttpsCertViewModel
    private lateinit var repository: HttpsCertRepository
    private lateinit var historyStore: HttpsCertHistoryStore

    private val sampleCertificateInfo = CertificateInfo(
        host = "google.com",
        port = 443,
        subject = DistinguishedName(cn = "google.com", o = "Google LLC", ou = null, c = "US"),
        issuer = DistinguishedName(cn = "GTS CA 1C3", o = "Google Trust Services LLC", ou = null, c = "US"),
        notBefore = "2024-01-01 00:00:00 UTC",
        notAfter = "2024-04-01 00:00:00 UTC",
        validityStatus = CertValidityStatus.VALID,
        daysUntilExpiry = 90,
        serialNumber = "ABC123",
        sha256Fingerprint = "AA:BB:CC:DD:EE:FF:00:11:22:33",
        sha1Fingerprint = "11:22:33:44:55:66:77:88:99:AA",
        subjectAltNames = listOf(SanEntry("DNS", "google.com"), SanEntry("DNS", "*.google.com")),
        keyAlgorithm = "RSA",
        keySize = 2048,
        version = 3,
        signatureAlgorithm = "SHA256withRSA",
        chainDepth = 3,
        chainPosition = 0,
    )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        repository = mockk()
        historyStore = mockk()

        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        // Stub save to avoid MockK exceptions during tests
        coEvery { historyStore.save(any()) } coAnswers { }
        // Default stub: unstubbed fetchCertificate calls return Error
        coEvery { repository.fetchCertificate(any(), any(), any<DnsAddressFamily>(), any()) } returns
            HttpsCertResult.Error("mock error")

        viewModel = HttpsCertViewModel(repository, historyStore)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial state is Idle`() = runTest {
        val state = viewModel.uiState.value
        assertTrue(state is HttpsCertUiState.Idle)
    }

    @Test
    fun `initial host is googlecom`() = runTest {
        assertEquals("google.com", viewModel.host.value)
    }

    @Test
    fun `initial port is 443`() = runTest {
        assertEquals("443", viewModel.port.value)
    }

    @Test
    fun `initial history is empty`() = runTest {
        assertTrue(viewModel.history.value.isEmpty())
    }

    @Test
    fun `onHostChange updates host value`() = runTest {
        viewModel.onHostChange("example.com")

        assertEquals("example.com", viewModel.host.value)
    }

    @Test
    fun `onHostChange resets state to Idle if not Idle`() = runTest {
        // First, fetch a cert to change state
        coEvery { repository.fetchCertificate(any(), any(), any<DnsAddressFamily>(), any()) } returns
            HttpsCertResult.Success(sampleCertificateInfo)

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(viewModel.uiState.value is HttpsCertUiState.Success)

        // Now change host - should reset to Idle
        viewModel.onHostChange("newhost.com")
        assertTrue(viewModel.uiState.value is HttpsCertUiState.Idle)
    }

    @Test
    fun `onPortChange accepts valid port`() = runTest {
        viewModel.onPortChange("8443")

        assertEquals("8443", viewModel.port.value)
    }

    @Test
    fun `onPortChange rejects non-numeric values`() = runTest {
        viewModel.onPortChange("abc")

        assertEquals("443", viewModel.port.value) // Should not change
    }

    @Test
    fun `onPortChange rejects ports longer than 5 digits`() = runTest {
        viewModel.onPortChange("123456")

        assertEquals("443", viewModel.port.value) // Should not change
    }

    @Test
    fun `onPortChange resets state to Idle if not Idle`() = runTest {
        coEvery { repository.fetchCertificate(any(), any(), any<DnsAddressFamily>(), any()) } returns
            HttpsCertResult.Success(sampleCertificateInfo)

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(viewModel.uiState.value is HttpsCertUiState.Success)

        viewModel.onPortChange("8443")
        assertTrue(viewModel.uiState.value is HttpsCertUiState.Idle)
    }

    @Test
    fun `fetchCert with blank host does nothing`() = runTest {
        viewModel.onHostChange("")
        viewModel.fetchCert()

        assertTrue(viewModel.uiState.value is HttpsCertUiState.Idle)
    }

    @Test
    fun `fetchCert with invalid port shows error`() = runTest {
        // "0" passes onPortChange validation but fails the range check in fetchCert
        viewModel.onPortChange("0")
        viewModel.fetchCert()

        val state = viewModel.uiState.value
        assertTrue(state is HttpsCertUiState.Error)

        val errorState = state as HttpsCertUiState.Error
        // message is UiText.Res pointing to the invalid-port string resource
        assertTrue(errorState.message is UiText.Res)
    }

    @Test
    fun `fetchCert with port out of range shows error`() = runTest {
        viewModel.onPortChange("70000")
        viewModel.fetchCert()

        val state = viewModel.uiState.value
        assertTrue(state is HttpsCertUiState.Error)

        val errorState = state as HttpsCertUiState.Error
        // message is UiText.Res pointing to the invalid-port string resource
        assertTrue(errorState.message is UiText.Res)
    }

    @Test
    fun `fetchCert with port 0 shows error`() = runTest {
        viewModel.onPortChange("0")
        viewModel.fetchCert()

        val state = viewModel.uiState.value
        assertTrue(state is HttpsCertUiState.Error)
    }

    @Test
    fun `fetchCert sets Loading state`() = runTest {
        coEvery { repository.fetchCertificate(any(), any(), any<DnsAddressFamily>(), any()) } returns
            HttpsCertResult.Success(sampleCertificateInfo)

        viewModel.fetchCert()

        // Before advanceUntilIdle, should be in Loading state
        assertTrue(viewModel.uiState.value is HttpsCertUiState.Loading)
    }

    @Test
    fun `fetchCert handles Success result`() = runTest {
        coEvery { repository.fetchCertificate("google.com", 443, DnsAddressFamily.SYSTEM, 30_000L) } returns
            HttpsCertResult.Success(sampleCertificateInfo)

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state is HttpsCertUiState.Success)

        val successState = state as HttpsCertUiState.Success
        assertEquals(sampleCertificateInfo, successState.info)
    }

    @Test
    fun `fetchCert handles CertExpired result`() = runTest {
        val expiredCert = sampleCertificateInfo.copy(
            validityStatus = CertValidityStatus.EXPIRED,
            daysUntilExpiry = -30
        )

        viewModel.onHostChange("expired.com")
        coEvery { repository.fetchCertificate("expired.com", 443, DnsAddressFamily.SYSTEM, 30_000L) } returns
            HttpsCertResult.CertExpired(listOf(expiredCert), "Certificate expired 2025-01-01 00:00:00 UTC")

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state is HttpsCertUiState.PartialSuccess)

        val partialState = state as HttpsCertUiState.PartialSuccess
        val leaf = partialState.chain.first()
        assertEquals(expiredCert.host, leaf.host)
        assertEquals(expiredCert.port, leaf.port)
        assertEquals(expiredCert.validityStatus, leaf.validityStatus)
        assertEquals(expiredCert.daysUntilExpiry, leaf.daysUntilExpiry)
        assertTrue(partialState.warningMessage is UiText.Res)
        assertEquals(R.string.https_cert_warning_expired, (partialState.warningMessage as UiText.Res).resId)
    }

    @Test
    fun `fetchCert handles UntrustedChain with chain`() = runTest {
        val chain = listOf(sampleCertificateInfo)
        viewModel.onHostChange("self-signed.com")
        coEvery { repository.fetchCertificate("self-signed.com", 443, DnsAddressFamily.SYSTEM, 30_000L) } returns
            HttpsCertResult.UntrustedChain(
                chain = chain,
                reason = "Self-signed certificate"
            )

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state is HttpsCertUiState.PartialSuccess)

        val partialState = state as HttpsCertUiState.PartialSuccess
        val leaf = partialState.chain.first()
        assertEquals(sampleCertificateInfo.host, leaf.host)
        assertEquals(sampleCertificateInfo.port, leaf.port)
        assertEquals(sampleCertificateInfo.validityStatus, leaf.validityStatus)
        assertEquals(sampleCertificateInfo.daysUntilExpiry, leaf.daysUntilExpiry)
        assertTrue(partialState.warningMessage is UiText.Res)
        assertEquals(R.string.https_cert_warning_untrusted, (partialState.warningMessage as UiText.Res).resId)
    }

    @Test
    fun `fetchCert handles UntrustedChain with cert data shows PartialSuccess`() = runTest {
        val info = CertificateInfo(
            host                 = "broken.com",
            port                 = 443,
            subject              = DistinguishedName(cn = "broken.com", o = null, ou = null, c = null),
            issuer               = DistinguishedName(cn = "Broken CA", o = null, ou = null, c = null),
            notBefore            = "2024-01-01 00:00:00 UTC",
            notAfter             = "2026-12-31 23:59:59 UTC",
            validityStatus       = CertValidityStatus.VALID,
            daysUntilExpiry      = 365,
            serialNumber         = "01",
            sha256Fingerprint    = "AA:BB",
            sha1Fingerprint      = "CC:DD",
            subjectAltNames      = emptyList(),
            keyAlgorithm         = "RSA",
            keySize              = 2048,
            version              = 3,
            signatureAlgorithm   = "SHA256withRSA",
            chainDepth           = 1,
            chainPosition             = 0,
         )
        viewModel.onHostChange("broken.com")
        coEvery { repository.fetchCertificate("broken.com", 443, DnsAddressFamily.SYSTEM, 30_000L) } returns
            HttpsCertResult.UntrustedChain(
                chain = listOf(info),
                reason = "TLS handshake failed"
             )

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state is HttpsCertUiState.PartialSuccess)

        val partialState = state as HttpsCertUiState.PartialSuccess
        assertTrue(partialState.warningMessage is UiText.Res)
        assertEquals(R.string.https_cert_warning_untrusted, (partialState.warningMessage as UiText.Res).resId)
        assertEquals(info, partialState.chain.first())
    }

    @Test
    fun `fetchCert handles UntrustedChain with multi-cert chain`() = runTest {
        val leaf = CertificateInfo(
            host = "app.example.com", port = 443,
            subject = DistinguishedName(cn = "app.example.com", o = null, ou = null, c = null),
            issuer = DistinguishedName(cn = "Intermediate CA", o = null, ou = null, c = null),
            notBefore = "2025-01-01 00:00:00 UTC", notAfter = "2027-01-01 00:00:00 UTC",
            validityStatus = CertValidityStatus.VALID, daysUntilExpiry = 500,
            serialNumber = "01", sha256Fingerprint = "AA:BB", sha1Fingerprint = "CC:DD",
            subjectAltNames = emptyList(), keyAlgorithm = "RSA", keySize = 2048,
            version = 3, signatureAlgorithm = "SHA256withRSA", chainDepth = 3, chainPosition = 0,
        )
        val intermediate = CertificateInfo(
            host = "app.example.com", port = 443,
            subject = DistinguishedName(cn = "Intermediate CA", o = null, ou = null, c = null),
            issuer = DistinguishedName(cn = "Root CA", o = "My Org", ou = null, c = "US"),
            notBefore = "2020-01-01 00:00:00 UTC", notAfter = "2035-01-01 00:00:00 UTC",
            validityStatus = CertValidityStatus.VALID, daysUntilExpiry = 5000,
            serialNumber = "02", sha256Fingerprint = "11:22", sha1Fingerprint = "33:44",
            subjectAltNames = emptyList(), keyAlgorithm = "ECDSA", keySize = 256,
            version = 3, signatureAlgorithm = "SHA256withECDSA", chainDepth = 3, chainPosition = 1,
        )
        val root = CertificateInfo(
            host = "app.example.com", port = 443,
            subject = DistinguishedName(cn = "Root CA", o = "My Org", ou = null, c = "US"),
            issuer = DistinguishedName(cn = "Root CA", o = "My Org", ou = null, c = "US"),
            notBefore = "2015-01-01 00:00:00 UTC", notAfter = "2045-01-01 00:00:00 UTC",
            validityStatus = CertValidityStatus.VALID, daysUntilExpiry = 10000,
            serialNumber = "03", sha256Fingerprint = "AA:BB:CC", sha1Fingerprint = "DD:EE:FF",
            subjectAltNames = emptyList(), keyAlgorithm = "RSA", keySize = 4096,
            version = 3, signatureAlgorithm = "SHA256withRSA", chainDepth = 3, chainPosition = 2,
        )
        val chain = listOf(leaf, intermediate, root)

        viewModel.onHostChange("untrusted.example.com")
        coEvery { repository.fetchCertificate("untrusted.example.com", 443, DnsAddressFamily.SYSTEM, 30_000L) } returns
            HttpsCertResult.UntrustedChain(chain = chain, reason = "Untrusted root")

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state is HttpsCertUiState.PartialSuccess)

        val partialState = state as HttpsCertUiState.PartialSuccess
        assertEquals(3, partialState.chain.size)
        assertEquals("app.example.com", partialState.chain[0].subject.cn)
        assertEquals("Intermediate CA", partialState.chain[1].subject.cn)
        assertEquals("Root CA", partialState.chain[2].subject.cn)
        assertEquals(0, partialState.chain[0].chainPosition)
        assertEquals(1, partialState.chain[1].chainPosition)
        assertEquals(2, partialState.chain[2].chainPosition)
        assertTrue(partialState.warningMessage is UiText.Res)
        assertEquals(R.string.https_cert_warning_untrusted, (partialState.warningMessage as UiText.Res).resId)
    }


    @Test
    fun `fetchCert handles NoNetwork result`() = runTest {
        viewModel.onHostChange("offline.com")
        coEvery { repository.fetchCertificate("offline.com", 443, DnsAddressFamily.SYSTEM, 30_000L) } returns
            HttpsCertResult.NoNetwork

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state is HttpsCertUiState.Error)

        val errorState = state as HttpsCertUiState.Error
        // No-network error is UiText.Res(R.string.https_cert_error_no_network)
        assertTrue(errorState.message is UiText.Res)
        assertEquals(R.string.https_cert_error_no_network, (errorState.message as UiText.Res).resId)
    }

    @Test
    fun `fetchCert handles HostnameUnresolved result`() = runTest {
        viewModel.onHostChange("nonexistent.invalid")
        coEvery { repository.fetchCertificate("nonexistent.invalid", 443, DnsAddressFamily.SYSTEM, 30_000L) } returns
            HttpsCertResult.HostnameUnresolved("nonexistent.invalid")

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state is HttpsCertUiState.Error)

        val errorState = state as HttpsCertUiState.Error
        // HostnameUnresolved maps to https_cert_error_hostname_unresolved resource
        assertTrue(errorState.message is UiText.Res)
        assertEquals(R.string.https_cert_error_hostname_unresolved, (errorState.message as UiText.Res).resId)
    }

    @Test
    fun `fetchCert handles HostnameUnresolved with noAaaaRecord using error_no_aaaa_record`() = runTest {
        viewModel.onHostChange("ipv4-only.example.com")
        coEvery { repository.fetchCertificate("ipv4-only.example.com", 443, DnsAddressFamily.SYSTEM, 30_000L) } returns
            HttpsCertResult.HostnameUnresolved("ipv4-only.example.com", noAaaaRecord = true)

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state is HttpsCertUiState.Error)

        val errorState = state as HttpsCertUiState.Error
        assertTrue(errorState.message is UiText.Res)
        val resMsg = errorState.message as UiText.Res
        assertEquals(R.string.error_no_aaaa_record, resMsg.resId)
        assertEquals(listOf("ipv4-only.example.com"), resMsg.formatArgs)
    }

    @Test
    fun `fetchCert handles Timeout result`() = runTest {
        viewModel.onHostChange("slow.com")
        coEvery { repository.fetchCertificate("slow.com", 443, DnsAddressFamily.SYSTEM, 30_000L) } returns
            HttpsCertResult.Timeout("slow.com")

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state is HttpsCertUiState.Error)

        val errorState = state as HttpsCertUiState.Error
        // Timeout maps to https_cert_error_timeout resource
        assertTrue(errorState.message is UiText.Res)
        assertEquals(R.string.https_cert_error_timeout, (errorState.message as UiText.Res).resId)
    }

    @Test
    fun `fetchCert handles generic Error result`() = runTest {
        viewModel.onHostChange("error.com")
        coEvery { repository.fetchCertificate("error.com", 443, DnsAddressFamily.SYSTEM, 30_000L) } returns
            HttpsCertResult.Error("Connection refused")

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state is HttpsCertUiState.Error)

        val errorState = state as HttpsCertUiState.Error
        // Generic HttpsCertResult.Error maps to UiText.Res(R.string.common_label_error)
        assertTrue(errorState.message is UiText.Res)
        assertEquals(R.string.common_label_error, (errorState.message as UiText.Res).resId)
    }

    @Test
    fun `selectHistoryEntry populates host and port`() = runTest {
        val entry = HttpsCertHistoryEntry(
            timestamp = "2024/01/15 10:30:00",
            host = "example.com",
            port = 8443,
            status = CertHistoryStatus.VALID,
            summary = "RSA 2048 · valid"
        )

        viewModel.selectHistoryEntry(entry)

        assertEquals("example.com", viewModel.host.value)
        assertEquals("8443", viewModel.port.value)
    }

    @Test
    fun `selectHistoryEntry triggers fetchCert`() = runTest {
        val entry = HttpsCertHistoryEntry(
            timestamp = "2024/01/15 10:30:00",
            host = "example.com",
            port = 443,
            status = CertHistoryStatus.VALID,
            summary = "RSA 2048"
        )

        coEvery { repository.fetchCertificate("example.com", 443, DnsAddressFamily.SYSTEM, 30_000L) } returns
            HttpsCertResult.Success(sampleCertificateInfo)

        viewModel.selectHistoryEntry(entry)
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(viewModel.uiState.value is HttpsCertUiState.Success)
    }

    @Test
    fun `reset returns to Idle state`() = runTest {
        coEvery { repository.fetchCertificate(any(), any(), any<DnsAddressFamily>(), any()) } returns
            HttpsCertResult.Success(sampleCertificateInfo)

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(viewModel.uiState.value is HttpsCertUiState.Success)

        viewModel.reset()
        assertTrue(viewModel.uiState.value is HttpsCertUiState.Idle)
    }

    @Test
    fun `reset cancels in-flight fetch job`() = runTest {
        coEvery { repository.fetchCertificate(any(), any(), any<DnsAddressFamily>(), any()) } returns
            HttpsCertResult.Success(sampleCertificateInfo)

        viewModel.fetchCert()
        viewModel.reset()

        assertTrue(viewModel.uiState.value is HttpsCertUiState.Idle)
    }

    @Test
    fun `history is loaded on init`() = runTest {
        val savedHistory = listOf(
            HttpsCertHistoryEntry(
                timestamp = "2024/01/15 10:30:00",
                host = "google.com",
                port = 443,
                status = CertHistoryStatus.VALID,
                summary = "RSA 2048 · valid"
            )
        )

        coEvery { historyStore.historyFlow } returns flowOf(savedHistory)

        val newViewModel = HttpsCertViewModel(repository, historyStore)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, newViewModel.history.value.size)
        assertEquals("google.com", newViewModel.history.value[0].host)
    }

    @Test
    fun `history is saved after successful fetch`() = runTest {
        coEvery { repository.fetchCertificate("google.com", 443, DnsAddressFamily.SYSTEM, 30_000L) } returns
            HttpsCertResult.Success(sampleCertificateInfo)

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify { historyStore.save(any()) }
    }

    @Test
    fun `history is deduplicated by host and port`() = runTest {
        coEvery { repository.fetchCertificate(any(), any(), any<DnsAddressFamily>(), any()) } returns
            HttpsCertResult.Success(sampleCertificateInfo)

        // Fetch same host+port twice
        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, viewModel.history.value.size)
    }

    @Test
    fun `history is capped at 5 entries`() = runTest {
        coEvery { repository.fetchCertificate(any(), any(), any<DnsAddressFamily>(), any()) } returns
            HttpsCertResult.Success(sampleCertificateInfo)

        // Fetch 6 different hosts
        for (i in 1..6) {
            viewModel.onHostChange("host${i}.example.com")
            viewModel.fetchCert()
            testDispatcher.scheduler.advanceUntilIdle()
        }

        assertEquals(5, viewModel.history.value.size)
    }

    @Test
    fun `history entry for expired certificate`() = runTest {
        val expiredCert = sampleCertificateInfo.copy(
            validityStatus = CertValidityStatus.EXPIRED,
            daysUntilExpiry = -30
        )

        coEvery { repository.fetchCertificate("expired.com", 443, DnsAddressFamily.SYSTEM, 30_000L) } returns
            HttpsCertResult.CertExpired(listOf(expiredCert), "Certificate expired 2025-01-01 00:00:00 UTC")

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify { historyStore.save(any()) }
    }

    @Test
    fun `history entry status for success with long validity`() = runTest {
        val longValidCert = sampleCertificateInfo.copy(
            validityStatus = CertValidityStatus.VALID,
            daysUntilExpiry = 400
        )

        coEvery { repository.fetchCertificate(any(), any(), any<DnsAddressFamily>(), any()) } returns
            HttpsCertResult.Success(longValidCert)

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify { historyStore.save(any()) }
    }

    @Test
    fun `history entry status for expiring soon`() = runTest {
        val expiringSoonCert = sampleCertificateInfo.copy(
            validityStatus = CertValidityStatus.EXPIRING_SOON,
            daysUntilExpiry = 15
        )

        coEvery { repository.fetchCertificate(any(), any(), any<DnsAddressFamily>(), any()) } returns
            HttpsCertResult.Success(expiringSoonCert)

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify { historyStore.save(any()) }
    }

    @Test
    fun `fetchCert trims host value`() = runTest {
        viewModel.onHostChange("  google.com  ")
        coEvery { repository.fetchCertificate("google.com", 443, DnsAddressFamily.SYSTEM, 30_000L) } returns
            HttpsCertResult.Success(sampleCertificateInfo)

        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        // Should have called repository with trimmed value
        coVerify { repository.fetchCertificate("google.com", 443, DnsAddressFamily.SYSTEM, 30_000L) }
    }

    @Test
    fun `multiple fetchCert calls cancel previous job`() = runTest {
        coEvery { repository.fetchCertificate(any(), any(), any<DnsAddressFamily>(), any()) } returns
            HttpsCertResult.Success(sampleCertificateInfo)

        // Start first fetch
        viewModel.fetchCert()

        // Start second fetch immediately
        viewModel.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        // Should complete without issues
        assertTrue(viewModel.uiState.value is HttpsCertUiState.Success)
    }

    @Test
    fun `fetchCert sets isProxyfied only when repository reports proxy used`() = runTest {
        val mockSettingsRepo = mockk<io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository>(relaxed = true)
        coEvery { mockSettingsRepo.proxyConfigFlow } returns flowOf(io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig(enabled = true))

        val capturedEntries = mutableListOf<List<HttpsCertHistoryEntry>>()
        coEvery { historyStore.save(capture(capturedEntries)) } coAnswers { }
        coEvery { repository.fetchCertificate("proxied.com", 443, DnsAddressFamily.SYSTEM, 30_000L) } returns
            HttpsCertResult.Success(sampleCertificateInfo, isProxyfied = true)
        coEvery { repository.fetchCertificate("direct.com", 443, DnsAddressFamily.SYSTEM, 30_000L) } returns
            HttpsCertResult.Success(sampleCertificateInfo, isProxyfied = false)

        val vm = HttpsCertViewModel(
            repository = repository,
            historyStore = historyStore,
            settingsRepository = mockSettingsRepo,
        )

        vm.onHostChange("proxied.com")
        vm.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue((vm.uiState.value as HttpsCertUiState.Success).isProxyfied)
        assertTrue(capturedEntries.last().first().isProxyfied)

        // PAC returned DIRECT even though global proxy toggle is enabled
        vm.onHostChange("direct.com")
        vm.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse((vm.uiState.value as HttpsCertUiState.Success).isProxyfied)
        assertFalse(capturedEntries.last().first().isProxyfied)
    }

    @Test
    fun `fetchCert with ipv6DnsResolution enabled passes forceIpv6 true to repository`() = runTest {
        val mockSettingsRepo = mockk<io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository>(relaxed = true)
        coEvery { mockSettingsRepo.proxyConfigFlow } returns flowOf(io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig(enabled = false))
        coEvery { mockSettingsRepo.ipv6DnsResolutionFlow } returns flowOf(true)

        coEvery { repository.fetchCertificate("google.com", 443, DnsAddressFamily.IPV6_ONLY, 30_000L) } returns HttpsCertResult.HostnameUnresolved("google.com")

        val vm = HttpsCertViewModel(
            repository = repository,
            historyStore = historyStore,
            settingsRepository = mockSettingsRepo,
        )

        vm.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify { repository.fetchCertificate("google.com", 443, DnsAddressFamily.IPV6_ONLY, 30_000L) }
        val state = vm.uiState.value
        assertTrue(state is HttpsCertUiState.Error)
        assertTrue((state as HttpsCertUiState.Error).isIpv6)
        assertTrue(vm.history.value.first().isIpv6)
    }

    @Test
    fun `fetchCert surfaces NoIpv6Network message when device has no routable IPv6`() = runTest {
        val mockSettingsRepo = mockk<io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository>(relaxed = true)
        coEvery { mockSettingsRepo.proxyConfigFlow } returns flowOf(io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig(enabled = false))
        coEvery { mockSettingsRepo.ipv6DnsResolutionFlow } returns flowOf(true)

        coEvery { repository.fetchCertificate("google.com", 443, DnsAddressFamily.IPV6_ONLY, 30_000L) } returns
            HttpsCertResult.NoIpv6Network("Device has no routable IPv6 address")

        val vm = HttpsCertViewModel(
            repository = repository,
            historyStore = historyStore,
            settingsRepository = mockSettingsRepo,
        )

        vm.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state is HttpsCertUiState.Error)
        assertEquals(UiText.Plain("Device has no routable IPv6 address"), (state as HttpsCertUiState.Error).message)
    }

    @Test
    fun `MDM unrelated change preserves user-edited fields while targeted change applies`() = runTest {
        val mdmFlow = MutableStateFlow(ManagedConfig(httpsCertHost = "internal.corp", httpsCertPort = "8443"))
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns mdmFlow
        }

        val vm = HttpsCertViewModel(
            repository = repository,
            historyStore = historyStore,
            managedConfigRepository = mdmRepo,
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("internal.corp", vm.host.value)
        assertEquals("8443", vm.port.value)

        vm.onHostChange("example.com")
        vm.onPortChange("443")

        mdmFlow.value = ManagedConfig(
            httpsCertHost = "internal.corp",
            httpsCertPort = "8443",
            ntpServer = "pool.ntp.org",
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("example.com", vm.host.value)
        assertEquals("443", vm.port.value)

        // Updating only httpsCertHost leaves user-edited port untouched
        mdmFlow.value = ManagedConfig(
            httpsCertHost = "api.corp",
            httpsCertPort = "8443",
            ntpServer = "pool.ntp.org",
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("api.corp", vm.host.value)
        assertEquals("443", vm.port.value)

        mdmFlow.value = ManagedConfig(httpsCertHost = "api.corp", httpsCertPort = "9443")
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("9443", vm.port.value)
    }

    @Test
    fun `onCleared unregisters ManagedConfigRepository`() = runTest {
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns MutableStateFlow(ManagedConfig())
        }
        val vm = HttpsCertViewModel(
            repository = repository,
            historyStore = historyStore,
            managedConfigRepository = mdmRepo,
        )

        ViewModel::class.java.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(vm)
        verify(exactly = 1) { mdmRepo.unregister() }
    }

    @Test
    fun `fetchCert reads timeoutSecondsFlow and passes timeoutMs and DnsTimeoutBudget`() = runTest {
        val mockSettingsRepo = mockk<io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(25)
        }
        var seenBudgetMs: Long? = null
        coEvery { repository.fetchCertificate("google.com", 443, DnsAddressFamily.SYSTEM, 25_000L) } coAnswers {
            seenBudgetMs = kotlin.coroutines.coroutineContext[DnsTimeoutBudget]?.timeoutMs
            HttpsCertResult.Success(sampleCertificateInfo)
        }

        val vm = HttpsCertViewModel(
            repository = repository,
            historyStore = historyStore,
            settingsRepository = mockSettingsRepo,
        )
        vm.fetchCert()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(25_000L, seenBudgetMs)
        coVerify(exactly = 1) { repository.fetchCertificate("google.com", 443, DnsAddressFamily.SYSTEM, 25_000L) }
        assertTrue(vm.uiState.value is HttpsCertUiState.Success)
    }

    @Test
    fun `fetchCert maps TimeoutCancellationException to timeout error state`() = runTest {
        val mockSettingsRepo = mockk<io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(2)
        }
        coEvery { repository.fetchCertificate("google.com", 443, DnsAddressFamily.SYSTEM, 2_000L) } coAnswers {
            kotlinx.coroutines.delay(5_000L)
            HttpsCertResult.Success(sampleCertificateInfo)
        }

        val vm = HttpsCertViewModel(
            repository = repository,
            historyStore = historyStore,
            settingsRepository = mockSettingsRepo,
        )
        vm.fetchCert()
        testDispatcher.scheduler.advanceTimeBy(2_500L)
        testDispatcher.scheduler.runCurrent()

        val state = vm.uiState.value
        assertTrue(state is HttpsCertUiState.Error)
        assertEquals(R.string.https_cert_error_timeout, ((state as HttpsCertUiState.Error).message as UiText.Res).resId)
    }
}
