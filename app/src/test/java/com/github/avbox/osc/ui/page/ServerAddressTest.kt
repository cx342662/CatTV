package com.github.avbox.osc.ui.page

import org.junit.Assert.*
import org.junit.Test

class ServerAddressTest {
    @Test fun separateFields() {
        assertEquals("http://192.168.1.2:8096/media/", libraryEndpoint("192.168.1.2",false,"8096","/media/"))
        assertEquals("https://example.org/",libraryEndpoint("example.org",true,"",""))
        assertNull(libraryEndpoint("example.org",true,"65536",""))
        assertNull(libraryEndpoint("foo@host",true,"",""))
    }
    @Test fun supportsReverseProxyAndLocalHosts() {
        assertEquals("https://example.org/media/", serverAddress(" https://example.org/media "))
        assertEquals("http://192.168.1.1:8096/", serverAddress("http://192.168.1.1:8096/"))
    }

    @Test fun avoidsSavingCredentialsAndInvalidAddresses() {
        listOf("file:///tmp", "https://a:b@host", "https://host/?key=x", "http://host:99999", "https://host/#secret", "").forEach {
            assertNull(serverAddress(it))
        }
    }
}
