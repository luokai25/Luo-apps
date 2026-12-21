package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserAddressTest {
    @Test fun trimsAndAddsHttpsToDomain() {
        assertEquals(BrowserAddressResult.Open("https://example.com"), parseBrowserAddress("  example.com  "))
    }

    @Test fun preservesExplicitHttpsUrl() {
        assertEquals(BrowserAddressResult.Open("https://example.com/path?q=one"), parseBrowserAddress("https://example.com/path?q=one"))
    }

    @Test fun acceptsHttpButDoesNotUpgradeIt() {
        assertEquals(BrowserAddressResult.Open("http://example.com"), parseBrowserAddress("http://example.com"))
    }

    @Test fun classifiesMultiWordTextAsSearch() {
        assertEquals(BrowserAddressResult.Search("cats and space"), parseBrowserAddress("cats and space"))
    }

    @Test fun rejectsDangerousSchemes() {
        assertTrue(parseBrowserAddress("javascript:alert(1)") is BrowserAddressResult.Invalid)
        assertTrue(parseBrowserAddress("file:///etc/passwd") is BrowserAddressResult.Invalid)
        assertTrue(parseBrowserAddress("data:text/html,hello") is BrowserAddressResult.Invalid)
    }

    @Test fun rejectsProtocolRelativeAndBackslashAddresses() {
        assertTrue(parseBrowserAddress("//example.com") is BrowserAddressResult.Invalid)
        assertTrue(parseBrowserAddress("https:\\\\example.com") is BrowserAddressResult.Invalid)
    }

    @Test fun rejectsCredentialsInAuthority() {
        assertTrue(parseBrowserAddress("https://user:pass@example.com") is BrowserAddressResult.Invalid)
    }

    @Test fun rejectsMalformedExplicitUrl() {
        assertTrue(parseBrowserAddress("https://") is BrowserAddressResult.Invalid)
        assertTrue(parseBrowserAddress("https://exa mple.com") is BrowserAddressResult.Invalid)
    }

    @Test fun rejectsControlCharacters() {
        assertTrue(parseBrowserAddress("example.com" + 0.toChar()) is BrowserAddressResult.Invalid)
    }

    @Test fun acceptsLocalhostForDevelopment() {
        assertEquals(BrowserAddressResult.Open("https://localhost:8080"), parseBrowserAddress("localhost:8080"))
    }

    @Test fun acceptsPublicHostWithExplicitPortAndPath() {
        assertEquals(
            BrowserAddressResult.Open("https://example.com:8443/search?q=luo"),
            parseBrowserAddress("example.com:8443/search?q=luo")
        )
    }

    @Test fun rejectsInvalidHostPortInsteadOfTreatingItAsAScheme() {
        assertTrue(parseBrowserAddress("example.com:99999") is BrowserAddressResult.Invalid)
        assertTrue(parseBrowserAddress("example.com:0") is BrowserAddressResult.Invalid)
    }
    @Test fun acceptsLocalhostWithoutExplicitPort() {
        assertEquals(BrowserAddressResult.Open("https://localhost"), parseBrowserAddress("localhost"))
    }

    @Test fun rejectsNonNumericPortRatherThanSearchingIt() {
        assertTrue(parseBrowserAddress("example.com:abc") is BrowserAddressResult.Invalid)
    }

    @Test fun rejectsPortAboveTcpRange() {
        assertTrue(parseBrowserAddress("https://example.com:65536") is BrowserAddressResult.Invalid)
    }
}
