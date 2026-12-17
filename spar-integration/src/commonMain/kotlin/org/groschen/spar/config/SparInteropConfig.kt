package org.groschen.spar.config

import org.groschen.core.model.Redactor
import org.groschen.core.model.toJvmCompatibleUtf8
import org.groschen.spar.GroschenBuildConfig

/**
 * Runtime configuration for SPAR / SAP CDC interoperability.
 *
 * Extracted application keys are NEVER hardcoded in version-controlled source files.
 * Keys may be supplied locally via untracked `local.properties` during private development
 * or entered by the user at runtime into Groschen's Keystore-encrypted vault.
 */
data class SparInteropConfig(
    val cdcApiDomain: String = DEFAULT_CDC_DOMAIN,
    val cdcApiKey: String = "",
    val cdcJwtApiKey: String = "",
    val appLanguage: String = "de",
    val totpAesKeyUtf8: String = "",
    val totpPepperUtf8: String = "",
    val sparNetworkEnabled: Boolean = true,
    val appBaseUrl: String = DEFAULT_APP_V9_BASE,
    val propertiesBaseUrl: String = DEFAULT_PROPERTIES_V3_BASE,
    val idsBaseUrl: String = DEFAULT_IDS_V3_BASE,
) {
    val effectiveJwtApiKey: String
        get() = cdcJwtApiKey.ifBlank { cdcApiKey }

    val hasCdcCredentialsConfigured: Boolean
        get() = cdcApiKey.isNotBlank() && effectiveJwtApiKey.isNotBlank()

    val hasTotpCryptoConfigured: Boolean
        get() = totpAesKeyUtf8.toJvmCompatibleUtf8().size == 32 && totpPepperUtf8.length == 16

    override fun toString(): String =
        "SparInteropConfig(domain=$cdcApiDomain, " +
            "cdcApiKey=${if (cdcApiKey.isNotBlank()) Redactor.REDACTED else "<unset>"}, " +
            "cdcJwtApiKey=${if (cdcJwtApiKey.isNotBlank()) Redactor.REDACTED else "<unset>"}, " +
            "hasTotpCrypto=$hasTotpCryptoConfigured, sparNetworkEnabled=$sparNetworkEnabled)"

    companion object {
        const val PRODUCTION_SPAR_HOST = "api-scp.spar-ics.com"
        const val DEFAULT_CDC_DOMAIN = "eu2.gigya.com"
        const val DEFAULT_APP_V9_BASE = "https://$PRODUCTION_SPAR_HOST/mobile/b2c/apps/spar/v1/spar-app-at/v9/"
        const val DEFAULT_PROPERTIES_V3_BASE = "https://$PRODUCTION_SPAR_HOST/mobile/b2c/properties/v3/spar-app-at/v1/"
        const val DEFAULT_IDS_V3_BASE = "https://$PRODUCTION_SPAR_HOST/mobile/b2c/ids/v3/spar-app-at/v2/"

        fun fromLocalBuildDefaults(sparNetworkEnabled: Boolean = true): SparInteropConfig =
            SparInteropConfig(
                cdcApiDomain = GroschenBuildConfig.LOCAL_CDC_DOMAIN.ifBlank { DEFAULT_CDC_DOMAIN },
                cdcApiKey = GroschenBuildConfig.LOCAL_CDC_API_KEY.trim(),
                cdcJwtApiKey = GroschenBuildConfig.LOCAL_CDC_JWT_API_KEY.trim(),
                totpAesKeyUtf8 = GroschenBuildConfig.LOCAL_TOTP_AES_KEY,
                totpPepperUtf8 = GroschenBuildConfig.LOCAL_TOTP_PEPPER,
                sparNetworkEnabled = sparNetworkEnabled,
            )
    }
}
