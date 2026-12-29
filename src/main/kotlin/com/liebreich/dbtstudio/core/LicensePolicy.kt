// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.security.Signature
import java.security.cert.CertPathBuilder
import java.security.cert.CertPathValidator
import java.security.cert.CertStore
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.cert.CollectionCertStoreParameters
import java.security.cert.PKIXBuilderParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509CertSelector
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Date

/**
 * Pure, fail-closed Freemium licensing policy for dbt Studio (JetBrains Marketplace).
 * Free features remain 100% unlocked forever with zero nag walls.
 *
 * Follows JetBrains Marketplace's official CheckLicense.java offline verification specification:
 *   - `eval:<epochMs>` — strictly numeric epoch-ms expiration, rejected when <= nowMs
 *   - `key:<licenseId>-<licensePartB64>-<sigB64>-<certB64>` — MIME Base64 + PKIX chain to JetBrains
 *     root CAs (checked at `cert.notBefore` for perpetual fallback compatibility) + RSA signature +
 *     `licenseId` & mandatory `products` code match
 *   - `stamp:<expectedMachineId>:<timeStamp>:<machineId>:<sigType>:<sigB64>:<certB64>[:<intermediateCerts...>]` —
 *     exact 6+ field JetBrains Floating License Server (FLS / IDE Services) format, MIME Base64,
 *     PKIX chain with intermediates checked at current time, RSA signature over `<timeStamp>:<machineId>`,
 *     `expectedMachineId == machineId`, and `|nowMs - timeStamp| < TIMESTAMP_VALIDITY_PERIOD_MS`
 *   - Plus `LicensingFacade.getExpirationDate(PRODUCT_CODE)` fail-closed expiration check for ALL states.
 *
 * Only JetBrains' two public X.509 root CA certificates are embedded (`revocationEnabled = false`,
 * zero private keys, zero network egress).
 */
object LicensePolicy {

    const val PRODUCT_CODE = "PLIEBREICHDBT"
    const val PLUGIN_ID = "com.liebreich.dbtstudio"
    const val DISPLAY_NAME = "dbt Studio"
    const val PRODUCT_URL = "https://liebreichsoftware.com/dbt-studio/"
    const val VENDOR_URL = "https://liebreichsoftware.com"
    const val SUPPORT_EMAIL = "support@liebreichsoftware.com"

    /** Exact JetBrains CheckLicense.java default validity window (1 hour) for FLS stamp freshness. */
    const val TIMESTAMP_VALIDITY_PERIOD_MS: Long = 60L * 60L * 1000L

    private val ALLOWED_SIG_ALGS = setOf(
        "SHA1withRSA",
        "SHA256withRSA",
        "SHA384withRSA",
        "SHA512withRSA",
        "MD5withRSA"
    )

    /**
     * Public root certificates from official JetBrains/marketplace-makemecoffee-plugin CheckLicense.java
     * (`JetProfile CA` and `License Servers CA`).
     */
    private val ROOT_CERTIFICATES = arrayOf(
        "-----BEGIN CERTIFICATE-----\n" +
            "MIIFOzCCAyOgAwIBAgIJANJssYOyg3nhMA0GCSqGSIb3DQEBCwUAMBgxFjAUBgNV\n" +
            "BAMMDUpldFByb2ZpbGUgQ0EwHhcNMTUxMDAyMTEwMDU2WhcNNDUxMDI0MTEwMDU2\n" +
            "WjAYMRYwFAYDVQQDDA1KZXRQcm9maWxlIENBMIICIjANBgkqhkiG9w0BAQEFAAOC\n" +
            "Ag8AMIICCgKCAgEA0tQuEA8784NabB1+T2XBhpB+2P1qjewHiSajAV8dfIeWJOYG\n" +
            "y+ShXiuedj8rL8VCdU+yH7Ux/6IvTcT3nwM/E/3rjJIgLnbZNerFm15Eez+XpWBl\n" +
            "m5fDBJhEGhPc89Y31GpTzW0vCLmhJ44XwvYPntWxYISUrqeR3zoUQrCEp1C6mXNX\n" +
            "EpqIGIVbJ6JVa/YI+pwbfuP51o0ZtF2rzvgfPzKtkpYQ7m7KgA8g8ktRXyNrz8bo\n" +
            "iwg7RRPeqs4uL/RK8d2KLpgLqcAB9WDpcEQzPWegbDrFO1F3z4UVNH6hrMfOLGVA\n" +
            "xoiQhNFhZj6RumBXlPS0rmCOCkUkWrDr3l6Z3spUVgoeea+QdX682j6t7JnakaOw\n" +
            "jzwY777SrZoi9mFFpLVhfb4haq4IWyKSHR3/0BlWXgcgI6w6LXm+V+ZgLVDON52F\n" +
            "LcxnfftaBJz2yclEwBohq38rYEpb+28+JBvHJYqcZRaldHYLjjmb8XXvf2MyFeXr\n" +
            "SopYkdzCvzmiEJAewrEbPUaTllogUQmnv7Rv9sZ9jfdJ/cEn8e7GSGjHIbnjV2ZM\n" +
            "Q9vTpWjvsT/cqatbxzdBo/iEg5i9yohOC9aBfpIHPXFw+fEj7VLvktxZY6qThYXR\n" +
            "Rus1WErPgxDzVpNp+4gXovAYOxsZak5oTV74ynv1aQ93HSndGkKUE/qA/JECAwEA\n" +
            "AaOBhzCBhDAdBgNVHQ4EFgQUo562SGdCEjZBvW3gubSgUouX8bMwSAYDVR0jBEEw\n" +
            "P4AUo562SGdCEjZBvW3gubSgUouX8bOhHKQaMBgxFjAUBgNVBAMMDUpldFByb2Zp\n" +
            "bGUgQ0GCCQDSbLGDsoN54TAMBgNVHRMEBTADAQH/MAsGA1UdDwQEAwIBBjANBgkq\n" +
            "hkiG9w0BAQsFAAOCAgEAjrPAZ4xC7sNiSSqh69s3KJD3Ti4etaxcrSnD7r9rJYpK\n" +
            "BMviCKZRKFbLv+iaF5JK5QWuWdlgA37ol7mLeoF7aIA9b60Ag2OpgRICRG79QY7o\n" +
            "uLviF/yRMqm6yno7NYkGLd61e5Huu+BfT459MWG9RVkG/DY0sGfkyTHJS5xrjBV6\n" +
            "hjLG0lf3orwqOlqSNRmhvn9sMzwAP3ILLM5VJC5jNF1zAk0jrqKz64vuA8PLJZlL\n" +
            "S9TZJIYwdesCGfnN2AETvzf3qxLcGTF038zKOHUMnjZuFW1ba/12fDK5GJ4i5y+n\n" +
            "fDWVZVUDYOPUixEZ1cwzmf9Tx3hR8tRjMWQmHixcNC8XEkVfztID5XeHtDeQ+uPk\n" +
            "X+jTDXbRb+77BP6n41briXhm57AwUI3TqqJFvoiFyx5JvVWG3ZqlVaeU/U9e0gxn\n" +
            "8qyR+ZA3BGbtUSDDs8LDnE67URzK+L+q0F2BC758lSPNB2qsJeQ63bYyzf0du3wB\n" +
            "/gb2+xJijAvscU3KgNpkxfGklvJD/oDUIqZQAnNcHe7QEf8iG2WqaMJIyXZlW3me\n" +
            "0rn+cgvxHPt6N4EBh5GgNZR4l0eaFEV+fxVsydOQYo1RIyFMXtafFBqQl6DDxujl\n" +
            "FeU3FZ+Bcp12t7dlM4E0/sS1XdL47CfGVj4Bp+/VbF862HmkAbd7shs7sDQkHbU=\n" +
            "-----END CERTIFICATE-----\n",
        "-----BEGIN CERTIFICATE-----\n" +
            "MIIFTDCCAzSgAwIBAgIJAMCrW9HV+hjZMA0GCSqGSIb3DQEBCwUAMB0xGzAZBgNV\n" +
            "BAMMEkxpY2Vuc2UgU2VydmVycyBDQTAgFw0xNjEwMTIxNDMwNTRaGA8yMTE2MTIy\n" +
            "NzE0MzA1NFowHTEbMBkGA1UEAwwSTGljZW5zZSBTZXJ2ZXJzIENBMIICIjANBgkq\n" +
            "hkiG9w0BAQEFAAOCAg8AMIICCgKCAgEAoT7LvHj3JKK2pgc5f02z+xEiJDcvlBi6\n" +
            "fIwrg/504UaMx3xWXAE5CEPelFty+QPRJnTNnSxqKQQmg2s/5tMJpL9lzGwXaV7a\n" +
            "rrcsEDbzV4el5mIXUnk77Bm/QVv48s63iQqUjVmvjQt9SWG2J7+h6X3ICRvF1sQB\n" +
            "yeat/cO7tkpz1aXXbvbAws7/3dXLTgAZTAmBXWNEZHVUTcwSg2IziYxL8HRFOH0+\n" +
            "GMBhHqa0ySmF1UTnTV4atIXrvjpABsoUvGxw+qOO2qnwe6ENEFWFz1a7pryVOHXg\n" +
            "P+4JyPkI1hdAhAqT2kOKbTHvlXDMUaxAPlriOVw+vaIjIVlNHpBGhqTj1aqfJpLj\n" +
            "qfDFcuqQSI4O1W5tVPRNFrjr74nDwLDZnOF+oSy4E1/WhL85FfP3IeQAIHdswNMJ\n" +
            "y+RdkPZCfXzSUhBKRtiM+yjpIn5RBY+8z+9yeGocoxPf7l0or3YF4GUpud202zgy\n" +
            "Y3sJqEsZksB750M0hx+vMMC9GD5nkzm9BykJS25hZOSsRNhX9InPWYYIi6mFm8QA\n" +
            "2Dnv8wxAwt2tDNgqa0v/N8OxHglPcK/VO9kXrUBtwCIfZigO//N3hqzfRNbTv/ZO\n" +
            "k9lArqGtcu1hSa78U4fuu7lIHi+u5rgXbB6HMVT3g5GQ1L9xxT1xad76k2EGEi3F\n" +
            "9B+tSrvru70CAwEAAaOBjDCBiTAdBgNVHQ4EFgQUpsRiEz+uvh6TsQqurtwXMd4J\n" +
            "8VEwTQYDVR0jBEYwRIAUpsRiEz+uvh6TsQqurtwXMd4J8VGhIaQfMB0xGzAZBgNV\n" +
            "BAMMEkxpY2Vuc2UgU2VydmVycyBDQYIJAMCrW9HV+hjZMAwGA1UdEwQFMAMBAf8w\n" +
            "CwYDVR0PBAQDAgEGMA0GCSqGSIb3DQEBCwUAA4ICAQCJ9+GQWvBS3zsgPB+1PCVc\n" +
            "oG6FY87N6nb3ZgNTHrUMNYdo7FDeol2DSB4wh/6rsP9Z4FqVlpGkckB+QHCvqU+d\n" +
            "rYPe6QWHIb1kE8ftTnwapj/ZaBtF80NWUfYBER/9c6To5moW63O7q6cmKgaGk6zv\n" +
            "St2IhwNdTX0Q5cib9ytE4XROeVwPUn6RdU/+AVqSOspSMc1WQxkPVGRF7HPCoGhd\n" +
            "vqebbYhpahiMWfClEuv1I37gJaRtsoNpx3f/jleoC/vDvXjAznfO497YTf/GgSM2\n" +
            "LCnVtpPQQ2vQbOfTjaBYO2MpibQlYpbkbjkd5ZcO5U5PGrQpPFrWcylz7eUC3c05\n" +
            "UVeygGIthsA/0hMCioYz4UjWTgi9NQLbhVkfmVQ5lCVxTotyBzoubh3FBz+wq2Qt\n" +
            "iElsBrCMR7UwmIu79UYzmLGt3/gBdHxaImrT9SQ8uqzP5eit54LlGbvGekVdAL5l\n" +
            "DFwPcSB1IKauXZvi1DwFGPeemcSAndy+Uoqw5XGRqE6jBxS7XVI7/4BSMDDRBz1u\n" +
            "a+JMGZXS8yyYT+7HdsybfsZLvkVmc9zVSDI7/MjVPdk6h0sLn+vuPC1bIi5edoNy\n" +
            "PdiG2uPH5eDO6INcisyPpLS4yFKliaO4Jjap7yzLU9pbItoWgCAYa2NpxuxHJ0tB\n" +
            "7tlDFnvaRnQukqSG+VqNWg==\n" +
            "-----END CERTIFICATE-----"
    )

    private val defaultTrustAnchors: Set<TrustAnchor> by lazy {
        val x509factory = CertificateFactory.getInstance("X.509")
        ROOT_CERTIFICATES.mapTo(HashSet()) { pem ->
            val cert = x509factory.generateCertificate(
                ByteArrayInputStream(pem.toByteArray(StandardCharsets.UTF_8))
            ) as X509Certificate
            TrustAnchor(cert, null)
        }
    }

    enum class LicenseState {
        LICENSED,
        EVALUATION,
        INITIALIZING,
        UNLICENSED
    }

    enum class Feature(val isPro: Boolean, val displayName: String) {
        PROJECT_DETECTION(false, "Project Detection & Icons"),
        CLI_RUN_CONFIGS(false, "dbt / dbtf CLI Run Configurations"),
        LINEAGE_BROWSER(false, "Manifest Lineage Browser"),
        REF_NAVIGATION(false, "ref() / source() Navigation"),
        OPEN_COMPILED_SQL(false, "Open Compiled SQL"),
        JSON_YAML_SCHEMAS(false, "dbt_project.yml & schema.yml Schemas"),
        STATE_IMPACT_VIEW(true, "Manifest State Impact View (Blast Radius)"),
        SLIM_CI_BUILDER(true, "Slim-CI Command Builder"),
        COMPILED_SQL_DIFF(true, "Compiled-SQL Side-by-Side Diff (Source/Prod vs Local)")
    }

    /**
     * Evaluates the confirmation stamp and expiration date returned by JetBrains `LicensingFacade`.
     * Strictly fail-closed against JetBrains' official public `ROOT_CERTIFICATES` via PKIX validation.
     */
    fun evaluateStamp(
        facadePresent: Boolean,
        confirmationStamp: String?,
        expirationDateMs: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
        expectedMachineId: String? = null,
        isIdeEvaluation: Boolean = false
    ): LicenseState = evaluateStampWithTrustAnchors(
        facadePresent = facadePresent,
        confirmationStamp = confirmationStamp,
        expirationDateMs = expirationDateMs,
        nowMs = nowMs,
        expectedMachineId = expectedMachineId,
        isIdeEvaluation = isIdeEvaluation,
        trustAnchors = defaultTrustAnchors
    )

    internal fun evaluateStampWithTrustAnchors(
        facadePresent: Boolean,
        confirmationStamp: String?,
        expirationDateMs: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
        expectedMachineId: String? = null,
        isIdeEvaluation: Boolean = false,
        trustAnchors: Set<TrustAnchor>
    ): LicenseState {
        if (!facadePresent) return LicenseState.INITIALIZING
        if (expirationDateMs != null && expirationDateMs <= nowMs) {
            return LicenseState.UNLICENSED
        }
        val stamp = confirmationStamp?.trim()
        // Reject NUL, non-CRLF control chars, and non-CRLF whitespace globally while permitting \r/\n
        // inside MIME Base64 blocks decoded by Base64.getMimeDecoder().
        if (stamp.isNullOrEmpty() || stamp.any { (it.isWhitespace() || it.code < 0x20) && it != '\r' && it != '\n' }) {
            return LicenseState.UNLICENSED
        }
        return when {
            stamp.startsWith("key:") -> {
                val payload = stamp.substring(4)
                if (isKeyPayloadValid(payload, nowMs, trustAnchors)) {
                    if (isIdeEvaluation && expirationDateMs != null && expirationDateMs <= nowMs) {
                        LicenseState.UNLICENSED
                    } else {
                        LicenseState.LICENSED
                    }
                } else {
                    LicenseState.UNLICENSED
                }
            }
            stamp.startsWith("stamp:") -> {
                val payload = stamp.substring(6)
                if (isLicenseServerStampValid(payload, nowMs, expectedMachineId, trustAnchors)) LicenseState.LICENSED
                else LicenseState.UNLICENSED
            }
            stamp.startsWith("eval:") -> {
                val payload = stamp.substring(5)
                if (isEvaluationPayloadValid(payload, nowMs)) LicenseState.EVALUATION
                else LicenseState.UNLICENSED
            }
            else -> LicenseState.UNLICENSED
        }
    }

    internal fun isEvaluationPayloadValid(evalPayload: String, nowMs: Long): Boolean {
        if (evalPayload.isEmpty() || !evalPayload.all { it in '0'..'9' }) return false
        val expiresAtMs = evalPayload.toLongOrNull() ?: return false
        return expiresAtMs > nowMs
    }

    internal fun isKeyPayloadValid(
        keyPayload: String,
        nowMs: Long = System.currentTimeMillis(),
        trustAnchors: Set<TrustAnchor> = defaultTrustAnchors
    ): Boolean {
        val parts = keyPayload.split('-')
        if (parts.size != 4 || parts.any { it.isBlank() }) return false
        val licenseId = parts[0]
        if (!isCleanToken(licenseId)) return false
        val licenseBytes = decodeBase64(parts[1]) ?: return false
        val signatureBytes = decodeBase64(parts[2]) ?: return false
        val certBytes = decodeBase64(parts[3]) ?: return false
        if (licenseBytes.isEmpty() || signatureBytes.isEmpty() || certBytes.isEmpty()) return false

        return try {
            // CheckLicense.java: checkValidityAtCurrentDate = false so perpetual fallback keys remain valid
            // after signing certificate rollover, while still enforcing full PKIX chain to trusted roots.
            val cert = verifyCertificateChain(
                certBytes = certBytes,
                intermediateCertsBytes = emptyList(),
                checkValidityAtCurrentDate = false,
                nowMs = nowMs,
                trustAnchors = trustAnchors
            ) ?: return false

            val algCandidates = listOfNotNull(
                cert.sigAlgName?.takeIf { it in ALLOWED_SIG_ALGS },
                "SHA256withRSA",
                "SHA1withRSA"
            ).distinct()
            val sigOk = algCandidates.any { alg ->
                verifySignature(alg, cert, licenseBytes, signatureBytes)
            }
            if (!sigOk) return false

            val jsonText = String(licenseBytes, StandardCharsets.UTF_8)
            val data = MiniJson.parseObject(jsonText)
            val payloadLicenseId = data["licenseId"] as? String ?: return false
            if (payloadLicenseId != licenseId) return false

            val products = data["products"] as? List<*> ?: return false
            products.any { item ->
                val code = (item as? Map<*, *>)?.get("code") as? String
                code == PRODUCT_CODE
            }
        } catch (_: Exception) {
            false
        }
    }

    internal fun isLicenseServerStampValid(
        stampPayload: String,
        nowMs: Long = System.currentTimeMillis(),
        expectedMachineId: String? = null,
        trustAnchors: Set<TrustAnchor> = defaultTrustAnchors
    ): Boolean {
        val parts = stampPayload.split(':')
        if (parts.size < 6) return false
        val stampExpectedMachineId = parts[0]
        val tsStr = parts[1]
        val machineId = parts[2]
        val signatureType = parts[3]
        val sigB64 = parts[4]
        val certB64 = parts[5]
        val intermediateB64s = parts.subList(6, parts.size)

        if (!isCleanToken(stampExpectedMachineId) || !isCleanToken(tsStr) || !isCleanToken(machineId)) return false
        if (!tsStr.all { it in '0'..'9' }) return false
        val timeStamp = tsStr.toLongOrNull() ?: return false
        if (timeStamp <= 0L || nowMs < 0L || tsStr != timeStamp.toString()) return false
        if (stampExpectedMachineId != machineId) return false
        if (!expectedMachineId.isNullOrBlank() && machineId != expectedMachineId) return false
        if (signatureType !in ALLOWED_SIG_ALGS) return false

        val ageMs = if (nowMs >= timeStamp) nowMs - timeStamp else timeStamp - nowMs
        if (ageMs >= TIMESTAMP_VALIDITY_PERIOD_MS) return false

        val signatureBytes = decodeBase64(sigB64) ?: return false
        val certBytes = decodeBase64(certB64) ?: return false
        if (signatureBytes.isEmpty() || certBytes.isEmpty()) return false

        val intermediateBytes = ArrayList<ByteArray>(intermediateB64s.size)
        for (b64 in intermediateB64s) {
            if (b64.isBlank()) return false
            val decoded = decodeBase64(b64) ?: return false
            if (decoded.isEmpty()) return false
            intermediateBytes.add(decoded)
        }

        return try {
            // CheckLicense.java: checkValidityAtCurrentDate = true — expired FLS certs cannot be trusted.
            val cert = verifyCertificateChain(
                certBytes = certBytes,
                intermediateCertsBytes = intermediateBytes,
                checkValidityAtCurrentDate = true,
                nowMs = nowMs,
                trustAnchors = trustAnchors
            ) ?: return false
            val signedData = "$timeStamp:$machineId".toByteArray(StandardCharsets.UTF_8)
            verifySignature(signatureType, cert, signedData, signatureBytes)
        } catch (_: Exception) {
            false
        }
    }

    private fun isCleanToken(value: String): Boolean =
        value.isNotEmpty() && value.none { it.isWhitespace() || it.code < 0x20 }

    private fun decodeBase64(value: String): ByteArray? = try {
        Base64.getMimeDecoder().decode(value.toByteArray(StandardCharsets.UTF_8))
    } catch (_: Exception) {
        null
    }

    private fun verifyCertificateChain(
        certBytes: ByteArray,
        intermediateCertsBytes: Collection<ByteArray>,
        checkValidityAtCurrentDate: Boolean,
        nowMs: Long,
        trustAnchors: Set<TrustAnchor>
    ): X509Certificate? = try {
        if (trustAnchors.isEmpty()) return null
        val x509factory = CertificateFactory.getInstance("X.509")
        val cert = x509factory.generateCertificate(ByteArrayInputStream(certBytes)) as? X509Certificate
            ?: return null

        val allCerts = HashSet<Certificate>()
        allCerts.add(cert)
        for (bytes in intermediateCertsBytes) {
            allCerts.add(x509factory.generateCertificate(ByteArrayInputStream(bytes)))
        }

        val selector = X509CertSelector().apply {
            certificate = cert
        }
        val pkixParams = PKIXBuilderParameters(trustAnchors, selector).apply {
            isRevocationEnabled = false
            date = if (!checkValidityAtCurrentDate) cert.notBefore else Date(nowMs)
            addCertStore(CertStore.getInstance("Collection", CollectionCertStoreParameters(allCerts)))
        }
        val path = CertPathBuilder.getInstance("PKIX").build(pkixParams).certPath ?: return null
        CertPathValidator.getInstance("PKIX").validate(path, pkixParams)
        cert
    } catch (_: Exception) {
        null
    }

    private fun verifySignature(alg: String, cert: X509Certificate, data: ByteArray, sigBytes: ByteArray): Boolean = try {
        val sig = Signature.getInstance(alg)
        sig.initVerify(cert.publicKey)
        sig.update(data)
        sig.verify(sigBytes)
    } catch (_: Exception) {
        false
    }

    fun isFeatureAllowed(feature: Feature, state: LicenseState): Boolean {
        if (!feature.isPro) return true
        return state == LicenseState.LICENSED || state == LicenseState.EVALUATION
    }

    fun proGateSummaryText(): String = buildString {
        appendLine("dbt Studio Pro unlocks the manifest-only engineering workflow — 100% offline, zero external servers:")
        appendLine("  • State Impact View — prod vs local manifest.json diff & transitive downstream blast radius (models, tests, snapshots, metrics, exposures)")
        appendLine("  • Slim-CI Command Builder — 1-click dbt / dbtf state:modified+ command generator (POSIX, PowerShell, GitHub Actions YAML) & direct runner")
        appendLine("  • Compiled-SQL Side-by-Side Diff — native IDE diff for Source Jinja vs Local Compiled SQL and Prod vs Local Compiled SQL")
        appendLine()
        appendLine("All free features (lineage browser, ref/source navigation, CLI run configs, open compiled SQL, YAML schemas) remain free forever with zero popups.")
        appendLine("Product code: $PRODUCT_CODE · See current pricing on JetBrains Marketplace.")
        append("Activate via Help -> Manage Subscriptions... -> Plugins -> dbt Studio, or visit $PRODUCT_URL")
    }
}
