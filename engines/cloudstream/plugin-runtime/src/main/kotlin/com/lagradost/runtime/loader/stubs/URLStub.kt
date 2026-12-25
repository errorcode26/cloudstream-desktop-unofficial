package com.lagradost.runtime.loader.stubs

import java.io.InputStream
import java.net.Proxy
import java.net.URL
import java.net.URLConnection

object URLStub {
    private val ALLOWED_PROTOCOLS = setOf("http", "https")

    private fun validateUrl(url: URL) {
        val proto = url.protocol?.lowercase().orEmpty()
        if (proto !in ALLOWED_PROTOCOLS) {
            throw SecurityException("Plugin Security: '$proto://' URLs are blocked!")
        }
    }

    @JvmStatic
    fun openConnection(url: URL): URLConnection {
        validateUrl(url)
        return url.openConnection()
    }

    @JvmStatic
    fun openConnection(url: URL, proxy: Proxy): URLConnection {
        validateUrl(url)
        return url.openConnection(proxy)
    }

    @JvmStatic
    fun openStream(url: URL): InputStream {
        validateUrl(url)
        return url.openStream()
    }

    @JvmStatic
    fun getContent(url: URL): Any {
        validateUrl(url)
        return url.content
    }

    @JvmStatic
    fun getContent(url: URL, classes: Array<Class<*>>): Any? {
        validateUrl(url)
        return url.getContent(classes)
    }
}
