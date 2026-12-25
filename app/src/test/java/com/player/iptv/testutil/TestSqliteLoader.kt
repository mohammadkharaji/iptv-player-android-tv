package com.player.iptv.testutil

import org.robolectric.shadows.util.SQLiteLibraryLoader
import java.io.File

internal object TestSqliteLoader {
    fun ensureLoaded() {
        try {
            SQLiteLibraryLoader.load()
        } catch (t: Throwable) {
            val dirPath = System.getProperty("iptv.test.sqlite.dir") ?: throw t
            val nativeDir = File(dirPath)
            val dllFile = File(nativeDir, "sqlite4java.dll")
            if (!dllFile.exists()) throw t

            val sqliteCls = Class.forName("com.almworks.sqlite4java.SQLite")
            sqliteCls
                .getMethod("setLibraryPath", String::class.java)
                .invoke(null, nativeDir.absolutePath)
            sqliteCls.getMethod("getLibraryVersion").invoke(null)

            val instanceField = SQLiteLibraryLoader::class.java.getDeclaredField("instance")
            instanceField.isAccessible = true
            val instance =
                instanceField.get(null) as? SQLiteLibraryLoader
                    ?: SQLiteLibraryLoader().also { instanceField.set(null, it) }
            val loadedField = SQLiteLibraryLoader::class.java.getDeclaredField("loaded")
            loadedField.isAccessible = true
            loadedField.setBoolean(instance, true)
        }
    }
}
