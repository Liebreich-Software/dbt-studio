// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.TrustAnchor
import java.security.cert.X509Certificate
import java.util.Base64

class LicensePolicyTest {

    @TempDir
    lateinit var tempDir: Path

    private data class TestCert(val privateKey: PrivateKey, val cert: X509Certificate, val certB64: String)

    private fun runKeytool(vararg args: String) {
        val keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString()
        val cmd = listOf(keytool) + args
        val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
        val output = proc.inputStream.bufferedReader().readText()
        check(proc.waitFor() == 0) { "keytool failed (${cmd.joinToString(" ")}): $output" }
    }

    private fun loadKeyAndCert(ksPath: Path, alias: String): TestCert {
        val ks = KeyStore.getInstance("PKCS12")
        Files.newInputStream(ksPath).use { ks.load(it, "changeit".toCharArray()) }
        val priv = ks.getKey(alias, "changeit".toCharArray()) as PrivateKey
        val cert = ks.getCertificate(alias) as X509Certificate
        val certB64 = Base64.getEncoder().encodeToString(cert.encoded)
        return TestCert(priv, cert, certB64)
    }

    private fun createSelfSignedCert(name: String, isCa: Boolean = false): TestCert {
        val ksPath = tempDir.resolve("$name.p12")
        val args = mutableListOf(
            "-genkeypair",
            "-alias", name,
            "-keyalg", "RSA",
            "-keysize", "2048",
            "-sigalg", "SHA256withRSA",
            "-validity", "365",
            "-dname", "CN=$name",
            "-storetype", "PKCS12",
            "-keystore", ksPath.toString(),
            "-storepass", "changeit",
            "-keypass", "changeit"
        )
        if (isCa) {
            args.addAll(listOf("-ext", "BasicConstraints:critical=ca:true", "-ext", "KeyUsage:critical=keyCertSign,cRLSign"))
        }
        runKeytool(*args.toTypedArray())
        return loadKeyAndCert(ksPath, name)
    }

    private fun createSignedCert(
        name: String,
        issuerKsPath: Path,
        issuerAlias: String,
        isCa: Boolean = false,
        startDate: String? = null,
        validityDays: Int = 30
    ): TestCert {
        val ksPath = tempDir.resolve("$name.p12")
        val csrPath = tempDir.resolve("$name.csr")
        val crtPath = tempDir.resolve("$name.crt")
        runKeytool(
            "-genkeypair", "-alias", name, "-keyalg", "RSA", "-keysize", "2048",
            "-sigalg", "SHA256withRSA", "-validity", "365", "-dname", "CN=$name",
            "-storetype", "PKCS12", "-keystore", ksPath.toString(),
            "-storepass", "changeit", "-keypass", "changeit"
        )
        runKeytool(
            "-certreq", "-alias", name, "-file", csrPath.toString(),
            "-keystore", ksPath.toString(), "-storepass", "changeit"
        )
        val genArgs = mutableListOf(
            "-gencert", "-alias", issuerAlias,
            "-infile", csrPath.toString(), "-outfile", crtPath.toString(),
            "-keystore", issuerKsPath.toString(), "-storepass", "changeit",
            "-rfc", "-validity", validityDays.toString()
        )
        if (startDate != null) {
            genArgs.addAll(listOf("-startdate", startDate))
        }
        if (isCa) {
            genArgs.addAll(listOf("-ext", "BasicConstraints:critical=ca:true", "-ext", "KeyUsage:critical=keyCertSign,cRLSign"))
        } else {
            genArgs.addAll(listOf("-ext", "BasicConstraints=ca:false", "-ext", "KeyUsage=digitalSignature"))
        }
        runKeytool(*genArgs.toTypedArray())

        val ks = KeyStore.getInstance("PKCS12")
        Files.newInputStream(ksPath).use { ks.load(it, "changeit".toCharArray()) }
        val priv = ks.getKey(name, "changeit".toCharArray()) as PrivateKey
        val cf = java.security.cert.CertificateFactory.getInstance("X.509")
        val cert = Files.newInputStream(crtPath).use { cf.generateCertificate(it) as X509Certificate }
        val certB64 = Base64.getEncoder().encodeToString(cert.encoded)
        return TestCert(priv, cert, certB64)
    }

    private fun wrapMimeBase64(bytes: ByteArray, lineSeparator: String = "\r\n"): String =
        Base64.getMimeEncoder(76, lineSeparator.toByteArray(StandardCharsets.UTF_8)).encodeToString(bytes)

    private fun signData(priv: PrivateKey, alg: String, bytes: ByteArray, mimeWrap: Boolean = false): String {
        val sig = Signature.getInstance(alg)
        sig.initSign(priv)
        sig.update(bytes)
        val raw = sig.sign()
        return if (mimeWrap) wrapMimeBase64(raw) else Base64.getEncoder().encodeToString(raw)
    }

    @Test
    fun failsClosedOnNullBlankUnknownForgedOrMalformedStamps() {
        val now = System.currentTimeMillis()
        assertEquals(LicensePolicy.LicenseState.INITIALIZING, LicensePolicy.evaluateStamp(false, "key:abc", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, null, nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "   ", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "key:", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "key:garbage", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "key:12345-ABCDE", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "stamp:", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "stamp:valid-server-token", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "eval:", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "eval:not-a-number", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "eval:2027-01-15", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "expired:123", nowMs = now))

        assertFalse(LicensePolicy.isFeatureAllowed(LicensePolicy.Feature.STATE_IMPACT_VIEW, LicensePolicy.LicenseState.UNLICENSED))
        assertFalse(LicensePolicy.isFeatureAllowed(LicensePolicy.Feature.SLIM_CI_BUILDER, LicensePolicy.LicenseState.INITIALIZING))
        assertFalse(LicensePolicy.isFeatureAllowed(LicensePolicy.Feature.COMPILED_SQL_DIFF, LicensePolicy.LicenseState.UNLICENSED))

        assertTrue(LicensePolicy.isFeatureAllowed(LicensePolicy.Feature.LINEAGE_BROWSER, LicensePolicy.LicenseState.UNLICENSED))
        assertTrue(LicensePolicy.isFeatureAllowed(LicensePolicy.Feature.CLI_RUN_CONFIGS, LicensePolicy.LicenseState.INITIALIZING))
        assertTrue(LicensePolicy.isFeatureAllowed(LicensePolicy.Feature.REF_NAVIGATION, LicensePolicy.LicenseState.UNLICENSED))
    }

    @Test
    fun rejectsExpiredAndBoundaryEvalEpochMs() {
        val now = System.currentTimeMillis()
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "eval:${now - 1}", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "eval:$now", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "eval:-100", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "eval:${now + 1000}\n9", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "eval:${now + 1000} 9", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "eval:999999999999999999999999", nowMs = now))
        assertEquals(LicensePolicy.LicenseState.UNLICENSED, LicensePolicy.evaluateStamp(true, "eval:${now + 1000}\u0000", nowMs = now))
    }

    @Test
    fun acceptsFutureEvalEpochMsOnlyWhenExpirationDateIsNotExpired() {
        val now = System.currentTimeMillis()
        val future = now + 14L * 24 * 3600 * 1000
        assertEquals(
            LicensePolicy.LicenseState.EVALUATION,
            LicensePolicy.evaluateStamp(true, "eval:$future", expirationDateMs = null, nowMs = now)
        )
        assertEquals(
            LicensePolicy.LicenseState.EVALUATION,
            LicensePolicy.evaluateStamp(true, "eval:$future", expirationDateMs = future, nowMs = now)
        )
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStamp(true, "eval:$future", expirationDateMs = now - 1000L, nowMs = now)
        )
        assertTrue(LicensePolicy.isFeatureAllowed(LicensePolicy.Feature.SLIM_CI_BUILDER, LicensePolicy.LicenseState.EVALUATION))
    }

    @Test
    fun verifiesSignedOfflineKeyWithPkixMimeWrappingAndStrictProducts() {
        val rootCa = createSelfSignedCert("rootkey", isCa = true)
        val leaf = createSignedCert("leafkey", tempDir.resolve("rootkey.p12"), "rootkey", isCa = false)
        val untrusted = createSelfSignedCert("untrustedkey", isCa = false)
        val anchors = setOf(TrustAnchor(rootCa.cert, null))
        val now = System.currentTimeMillis()

        val licenseId = "LIC98765"
        val validJson = """{"licenseId":"$licenseId","products":[{"code":"${LicensePolicy.PRODUCT_CODE}"}]}"""
        val validBytes = validJson.toByteArray(StandardCharsets.UTF_8)
        val validB64 = Base64.getEncoder().encodeToString(validBytes)
        val validSig = signData(leaf.privateKey, "SHA256withRSA", validBytes)
        val validStamp = "key:$licenseId-$validB64-$validSig-${leaf.certB64}"

        // Valid against configured PKIX root CA
        assertEquals(
            LicensePolicy.LicenseState.LICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, validStamp, expirationDateMs = now + 86_400_000L, nowMs = now, trustAnchors = anchors)
        )

        // Real MIME \r\n-wrapped offline activation key passes
        val mimeValidB64 = wrapMimeBase64(validBytes, "\r\n")
        val mimeValidSig = signData(leaf.privateKey, "SHA256withRSA", validBytes, mimeWrap = true)
        val mimeLeafCert = wrapMimeBase64(leaf.cert.encoded, "\n")
        val mimeStamp = "key:$licenseId-$mimeValidB64-$mimeValidSig-$mimeLeafCert"
        assertEquals(
            LicensePolicy.LicenseState.LICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, mimeStamp, expirationDateMs = now + 86_400_000L, nowMs = now, trustAnchors = anchors)
        )

        // Production evaluateStamp() trusts ONLY official JetBrains ROOT_CERTIFICATES -> rejects test CA
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStamp(true, validStamp, expirationDateMs = now + 86_400_000L, nowMs = now)
        )

        // Untrusted self-signed leaf rejected even with test trust anchor configured
        val untrustedSig = signData(untrusted.privateKey, "SHA256withRSA", validBytes)
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(
                true, "key:$licenseId-$validB64-$untrustedSig-${untrusted.certB64}", nowMs = now, trustAnchors = anchors
            )
        )

        // Expired facade expirationDate overrides valid key
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, validStamp, expirationDateMs = now - 1L, nowMs = now, trustAnchors = anchors)
        )
        // Wrong licenseId in prefix
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, "key:OTHERID-$validB64-$validSig-${leaf.certB64}", nowMs = now, trustAnchors = anchors)
        )
        // Tampered payload
        val tamperedJson = """{"licenseId":"$licenseId","products":[{"code":"${LicensePolicy.PRODUCT_CODE}"}],"extra":1}"""
        val tamperedB64 = Base64.getEncoder().encodeToString(tamperedJson.toByteArray(StandardCharsets.UTF_8))
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, "key:$licenseId-$tamperedB64-$validSig-${leaf.certB64}", nowMs = now, trustAnchors = anchors)
        )
        // Wrong product code (e.g. PyCharm PY key)
        val wrongProdBytes = """{"licenseId":"$licenseId","products":[{"code":"PY"}]}""".toByteArray(StandardCharsets.UTF_8)
        val wrongProdB64 = Base64.getEncoder().encodeToString(wrongProdBytes)
        val wrongProdSig = signData(leaf.privateKey, "SHA256withRSA", wrongProdBytes)
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, "key:$licenseId-$wrongProdB64-$wrongProdSig-${leaf.certB64}", nowMs = now, trustAnchors = anchors)
        )
        // Missing products array -> REJECT (fail closed)
        val missingProdBytes = """{"licenseId":"$licenseId"}""".toByteArray(StandardCharsets.UTF_8)
        val missingProdB64 = Base64.getEncoder().encodeToString(missingProdBytes)
        val missingProdSig = signData(leaf.privateKey, "SHA256withRSA", missingProdBytes)
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, "key:$licenseId-$missingProdB64-$missingProdSig-${leaf.certB64}", nowMs = now, trustAnchors = anchors)
        )
        // Empty products array -> REJECT (fail closed)
        val emptyProdBytes = """{"licenseId":"$licenseId","products":[]}""".toByteArray(StandardCharsets.UTF_8)
        val emptyProdB64 = Base64.getEncoder().encodeToString(emptyProdBytes)
        val emptyProdSig = signData(leaf.privateKey, "SHA256withRSA", emptyProdBytes)
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, "key:$licenseId-$emptyProdB64-$emptyProdSig-${leaf.certB64}", nowMs = now, trustAnchors = anchors)
        )
    }

    @Test
    fun verifiesExactSixAndSevenFieldFlsStampsWithPkixAndFreshness() {
        val rootCa = createSelfSignedCert("rootfls", isCa = true)
        val interCa = createSignedCert("interfls", tempDir.resolve("rootfls.p12"), "rootfls", isCa = true)
        val directLeaf = createSignedCert("leaffls", tempDir.resolve("rootfls.p12"), "rootfls", isCa = false)
        val chainLeaf = createSignedCert("chainleaffls", tempDir.resolve("interfls.p12"), "interfls", isCa = false)
        val expiredLeaf = createSignedCert(
            "expiredfls", tempDir.resolve("rootfls.p12"), "rootfls", isCa = false,
            startDate = "-60d", validityDays = 30
        )
        val untrusted = createSelfSignedCert("untrustedfls", isCa = false)
        val anchors = setOf(TrustAnchor(rootCa.cert, null))
        // Capture `now` AFTER keytool generates certs so leaf.notBefore <= now <= leaf.notAfter.
        val now = System.currentTimeMillis()

        val ts = now.toString()
        val machineId = "mach-abc-123"
        val signedPayload = "$ts:$machineId".toByteArray(StandardCharsets.UTF_8)

        // Valid 6-field official FLS format: expectedMachineId:timeStamp:machineId:sigType:sigB64:certB64
        val sig6 = signData(directLeaf.privateKey, "SHA256withRSA", signedPayload)
        val stamp6 = "stamp:$machineId:$ts:$machineId:SHA256withRSA:$sig6:${directLeaf.certB64}"
        assertEquals(
            LicensePolicy.LicenseState.LICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, stamp6, expirationDateMs = now + 10_000L, nowMs = now, expectedMachineId = machineId, trustAnchors = anchors)
        )

        // Valid 7-field FLS format WITH intermediate CA + MIME \r\n wrapping
        val sig7 = signData(chainLeaf.privateKey, "SHA256withRSA", signedPayload, mimeWrap = true)
        val leafMime = wrapMimeBase64(chainLeaf.cert.encoded, "\r\n")
        val interMime = wrapMimeBase64(interCa.cert.encoded, "\n")
        val stamp7 = "stamp:$machineId:$ts:$machineId:SHA256withRSA:$sig7:$leafMime:$interMime"
        assertEquals(
            LicensePolicy.LicenseState.LICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, stamp7, expirationDateMs = now + 10_000L, nowMs = now, trustAnchors = anchors)
        )

        // Missing intermediate cert breaks PKIX chain -> REJECT
        val stamp7MissingInter = "stamp:$machineId:$ts:$machineId:SHA256withRSA:$sig7:$leafMime"
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, stamp7MissingInter, nowMs = now, trustAnchors = anchors)
        )

        // Production evaluateStamp() trusts ONLY JetBrains ROOT_CERTIFICATES -> rejects test CA
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStamp(true, stamp6, expirationDateMs = now + 10_000L, nowMs = now, expectedMachineId = machineId)
        )

        // Old broken 5-field format -> REJECT
        val oldFiveField = "stamp:$ts:$machineId:SHA256withRSA:$sig6:${directLeaf.certB64}"
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, oldFiveField, nowMs = now, trustAnchors = anchors)
        )

        // expectedMachineId != machineId inside stamp -> REJECT
        val mismatchedInner = "stamp:other-mach:$ts:$machineId:SHA256withRSA:$sig6:${directLeaf.certB64}"
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, mismatchedInner, nowMs = now, trustAnchors = anchors)
        )

        // Caller expectedMachineId mismatch -> REJECT
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, stamp6, nowMs = now, expectedMachineId = "other-machine", trustAnchors = anchors)
        )

        // Stale FLS timestamp outside TIMESTAMP_VALIDITY_PERIOD_MS -> REJECT
        val staleTs = (now - LicensePolicy.TIMESTAMP_VALIDITY_PERIOD_MS).toString()
        val staleSig = signData(directLeaf.privateKey, "SHA256withRSA", "$staleTs:$machineId".toByteArray(StandardCharsets.UTF_8))
        val staleStamp = "stamp:$machineId:$staleTs:$machineId:SHA256withRSA:$staleSig:${directLeaf.certB64}"
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, staleStamp, nowMs = now, trustAnchors = anchors)
        )

        // Future timestamp outside validity window -> REJECT
        val futureTs = (now + LicensePolicy.TIMESTAMP_VALIDITY_PERIOD_MS).toString()
        val futureSig = signData(directLeaf.privateKey, "SHA256withRSA", "$futureTs:$machineId".toByteArray(StandardCharsets.UTF_8))
        val futureStamp = "stamp:$machineId:$futureTs:$machineId:SHA256withRSA:$futureSig:${directLeaf.certB64}"
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, futureStamp, nowMs = now, trustAnchors = anchors)
        )

        // Untrusted leaf cert -> REJECT
        val untrustedSig = signData(untrusted.privateKey, "SHA256withRSA", signedPayload)
        val untrustedStamp = "stamp:$machineId:$ts:$machineId:SHA256withRSA:$untrustedSig:${untrusted.certB64}"
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, untrustedStamp, nowMs = now, trustAnchors = anchors)
        )

        // Expired leaf cert in FLS stamp -> REJECT (checkValidityAtCurrentDate = true)
        val expiredSig = signData(expiredLeaf.privateKey, "SHA256withRSA", signedPayload)
        val expiredCertStamp = "stamp:$machineId:$ts:$machineId:SHA256withRSA:$expiredSig:${expiredLeaf.certB64}"
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, expiredCertStamp, nowMs = now, trustAnchors = anchors)
        )

        // Trailing empty intermediate separator -> REJECT
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, "$stamp6:", nowMs = now, trustAnchors = anchors)
        )

        // Tampered timestamp -> REJECT
        assertEquals(
            LicensePolicy.LicenseState.UNLICENSED,
            LicensePolicy.evaluateStampWithTrustAnchors(true, "stamp:$machineId:${now + 1}:$machineId:SHA256withRSA:$sig6:${directLeaf.certB64}", nowMs = now, trustAnchors = anchors)
        )
    }

    @Test
    fun proGateCopyHasNoHardcodedPricesAndUsesManageSubscriptions() {
        val text = LicensePolicy.proGateSummaryText()
        assertFalse(text.contains("$129"), "Must not hardcode USD price")
        assertFalse(text.contains("$49"), "Must not hardcode USD price")
        assertFalse(text.contains("$"), "Must not hardcode currency symbol")
        assertFalse(text.contains("Help -> Register..."), "Must not reference obsolete Register menu")
        assertTrue(text.contains("Help -> Manage Subscriptions..."))
        assertTrue(text.contains(LicensePolicy.PRODUCT_CODE))
        assertTrue(text.contains(LicensePolicy.PRODUCT_URL))
    }
}
