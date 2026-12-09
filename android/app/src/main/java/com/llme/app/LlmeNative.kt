package com.llme.app

import com.llme.bridge.FfiMediaInfo
import com.llme.bridge.llmeEngineVersion
import com.llme.bridge.llmeFormatMediainfoReport
import com.llme.bridge.llmeInspectFd

object LlmeNative {
    @Volatile
    private var loaded = false

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            System.loadLibrary("avutil")
            System.loadLibrary("avcodec")
            System.loadLibrary("avformat")
            System.loadLibrary("llme_ffi")
            loaded = true
        }
    }

    fun engineVersion(): String {
        ensureLoaded()
        return llmeEngineVersion()
    }

    fun inspectFd(fd: Int, fileName: String): FfiMediaInfo {
        ensureLoaded()
        return llmeInspectFd(fd, fileName)
    }

    fun formatReport(info: FfiMediaInfo, fullPath: String?, hidePath: Boolean): String {
        ensureLoaded()
        return llmeFormatMediainfoReport(info, fullPath, hidePath)
    }
}
