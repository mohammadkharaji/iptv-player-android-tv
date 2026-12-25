package com.player.iptv.core.security

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.player.iptv.BuildConfig
import com.player.iptv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.xmlpull.v1.XmlPullParser

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class NetworkSecurityConfigTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun networkSecurityConfig_allowsCleartextGloballyForIptv_andRestrictsHttpsOnlyToGithub() {
        val parser = context.resources.getXml(R.xml.network_security_config)
        var baseConfigCleartext: String? = null
        var inRestrictedDomainConfig = false
        val restrictedDomains = mutableMapOf<String, String?>()
        val anyCleartextFalseDomainConfig = mutableListOf<String?>()

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG ->
                    when (parser.name) {
                        "base-config" -> {
                            baseConfigCleartext = parser.getAttributeValue(null, "cleartextTrafficPermitted")
                        }
                        "domain-config" -> {
                            val permitted = parser.getAttributeValue(null, "cleartextTrafficPermitted")
                            anyCleartextFalseDomainConfig.add(permitted)
                            inRestrictedDomainConfig = permitted == "false"
                        }
                        "domain" -> {
                            if (inRestrictedDomainConfig) {
                                val includeSub = parser.getAttributeValue(null, "includeSubdomains")
                                val domainName = parser.nextText().trim()
                                restrictedDomains[domainName] = includeSub
                            }
                        }
                    }
                XmlPullParser.END_TAG ->
                    if (parser.name == "domain-config") {
                        inRestrictedDomainConfig = false
                    }
            }
            eventType = parser.next()
        }

        assertEquals(
            "base-config MUST permit cleartext for IPTV HTTP links",
            "true",
            baseConfigCleartext,
        )
        assertEquals(listOf("false"), anyCleartextFalseDomainConfig)
        assertEquals(
            mapOf(
                "github.com" to "true",
                "api.github.com" to "true",
                "githubusercontent.com" to "true",
            ),
            restrictedDomains,
        )
    }

    @Test
    fun dataExtractionAndBackupRules_excludeSharedPrefDatabaseAndDatastore() {
        val cloudExcludes = mutableSetOf<Pair<String, String>>()
        val transferExcludes = mutableSetOf<Pair<String, String>>()
        var currentSection: String? = null

        val parser = context.resources.getXml(R.xml.data_extraction_rules)
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG ->
                    when (parser.name) {
                        "cloud-backup", "device-transfer" -> currentSection = parser.name
                        "exclude" -> {
                            val domain = parser.getAttributeValue(null, "domain").orEmpty()
                            val path = parser.getAttributeValue(null, "path").orEmpty()
                            when (currentSection) {
                                "cloud-backup" -> cloudExcludes.add(domain to path)
                                "device-transfer" -> transferExcludes.add(domain to path)
                            }
                        }
                    }
                XmlPullParser.END_TAG ->
                    if (parser.name == "cloud-backup" || parser.name == "device-transfer") {
                        currentSection = null
                    }
            }
            event = parser.next()
        }

        val expectedExcludes =
            setOf(
                "sharedpref" to ".",
                "database" to ".",
                "file" to "datastore/",
            )
        assertEquals(expectedExcludes, cloudExcludes)
        assertEquals(expectedExcludes, transferExcludes)

        val backupExcludes = mutableSetOf<Pair<String, String>>()
        val backupParser = context.resources.getXml(R.xml.backup_rules)
        var bEvent = backupParser.eventType
        while (bEvent != XmlPullParser.END_DOCUMENT) {
            if (bEvent == XmlPullParser.START_TAG && backupParser.name == "exclude") {
                val domain = backupParser.getAttributeValue(null, "domain").orEmpty()
                val path = backupParser.getAttributeValue(null, "path").orEmpty()
                backupExcludes.add(domain to path)
            }
            bEvent = backupParser.next()
        }
        assertEquals(expectedExcludes, backupExcludes)
    }

    @Test
    @Suppress("DEPRECATION")
    fun requestInstallPackagesPermission_matchesFlavorSelfUpdateFlag() {
        val pkgInfo =
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_PERMISSIONS,
            )
        val permissions = pkgInfo.requestedPermissions?.toSet().orEmpty()
        if (BuildConfig.ENABLE_SELF_UPDATE) {
            assertTrue(
                "github flavor must declare REQUEST_INSTALL_PACKAGES",
                "android.permission.REQUEST_INSTALL_PACKAGES" in permissions,
            )
        } else {
            assertFalse(
                "play flavor must NOT declare REQUEST_INSTALL_PACKAGES",
                "android.permission.REQUEST_INSTALL_PACKAGES" in permissions,
            )
        }
    }
}
