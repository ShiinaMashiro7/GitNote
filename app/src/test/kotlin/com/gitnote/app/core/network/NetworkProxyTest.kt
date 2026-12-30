package com.gitnote.app.core.network

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkProxyTest {
  @Test
  fun `valid hosts and ports pass validation`() {
    assertNull(NetworkProxyRules.validate("192.168.1.10", 7890))
    assertNull(NetworkProxyRules.validate("  proxy.example.com  ", 1080))
    assertNull(NetworkProxyRules.validate("localhost", 65535))
    assertNull(NetworkProxyRules.validate("[::1]", 8080))
    assertNull(NetworkProxyRules.validate("2001:db8::1", 3128))
  }

  @Test
  fun `invalid hosts and ports are rejected with specific reasons`() {
    assertTrue(NetworkProxyRules.validate("", 7890)!!.contains("不能为空"))
    assertTrue(NetworkProxyRules.validate("http://proxy.example.com", 7890)!!.contains("http://"))
    assertTrue(NetworkProxyRules.validate("proxy.example.com/path", 7890)!!.contains("格式无效"))
    assertTrue(NetworkProxyRules.validate("proxy example.com", 7890)!!.contains("格式无效"))
    assertTrue(NetworkProxyRules.validate("user@proxy.example.com", 7890)!!.contains("格式无效"))
    assertTrue(NetworkProxyRules.validate("proxy.example.com", 0)!!.contains("端口"))
    assertTrue(NetworkProxyRules.validate("proxy.example.com", 65536)!!.contains("端口"))
    assertTrue(NetworkProxyRules.validate("[::1", 8080)!!.contains("格式"))
  }

  @Test
  fun `normalizeHost strips ipv6 brackets`() {
    assertEquals("::1", NetworkProxyRules.normalizeHost(" [::1] "))
    assertEquals("proxy.example.com", NetworkProxyRules.normalizeHost("proxy.example.com"))
  }

  @Test
  fun `disabled or invalid config produces no proxy`() {
    assertNull(NetworkProxyConfig().toHttpProxy())
    assertNull(NetworkProxyConfig(enabled = true, host = "", port = 7890).toHttpProxy())
    assertNull(NetworkProxyConfig(enabled = true, host = "http://x", port = 7890).toHttpProxy())

    val proxy = NetworkProxyConfig(enabled = true, host = " 192.168.1.10 ", port = 7890).toHttpProxy()
    assertNotNull(proxy)
    assertEquals(Proxy.Type.HTTP, proxy!!.type())
    val address = proxy.address() as InetSocketAddress
    assertEquals("192.168.1.10", address.hostString)
    assertEquals(7890, address.port)
    assertTrue(address.isUnresolved)
  }

  @Test
  fun `dynamic selector uses configured proxy when enabled`() {
    val fallback = RecordingProxySelector()
    val selector =
      DynamicProxySelector(
        configProvider = { NetworkProxyConfig(enabled = true, host = "127.0.0.1", port = 7890) },
        fallback = fallback,
      )
    val proxies = selector.select(URI("https://api.github.com/repos/a/b"))
    assertEquals(1, proxies.size)
    assertEquals(Proxy.Type.HTTP, proxies[0].type())
    val address = proxies[0].address() as InetSocketAddress
    assertEquals("127.0.0.1", address.hostString)
    assertEquals(7890, address.port)
    assertEquals(0, fallback.selectCalls)
  }

  @Test
  fun `dynamic selector falls back to system selector when disabled`() {
    val fallback = RecordingProxySelector()
    val selector =
      DynamicProxySelector(
        configProvider = { NetworkProxyConfig(enabled = false, host = "127.0.0.1", port = 7890) },
        fallback = fallback,
      )
    val proxies = selector.select(URI("https://api.github.com"))
    assertEquals(fallback.proxies, proxies)
    assertEquals(1, fallback.selectCalls)
  }

  @Test
  fun `dynamic selector falls back to direct when no system selector`() {
    val selector =
      DynamicProxySelector(
        configProvider = { NetworkProxyConfig(enabled = true, host = "bad host", port = 7890) },
        fallback = null,
      )
    assertEquals(listOf(Proxy.NO_PROXY), selector.select(URI("https://api.github.com")))
  }

  @Test
  fun `dynamic selector reads latest config on every selection`() {
    var config = NetworkProxyConfig(enabled = false)
    val selector = DynamicProxySelector(configProvider = { config }, fallback = RecordingProxySelector())

    assertTrue(selector.select(URI("https://api.github.com")).first().type() != Proxy.Type.HTTP)
    config = NetworkProxyConfig(enabled = true, host = "proxy.local", port = 8888)
    val configured = selector.select(URI("https://api.github.com")).first()
    assertEquals(Proxy.Type.HTTP, configured.type())
    assertEquals(8888, (configured.address() as InetSocketAddress).port)
    config = NetworkProxyConfig(enabled = false)
    assertTrue(selector.select(URI("https://api.github.com")).first().type() != Proxy.Type.HTTP)
  }

  @Test
  fun `dynamic selector reads the system fallback at selection time`() {
    val first = RecordingProxySelector()
    val second =
      RecordingProxySelector(
        proxies = listOf(Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("second", 1080))),
      )
    var systemSelector: ProxySelector? = first
    val selector =
      DynamicProxySelector(
        configProvider = { NetworkProxyConfig(enabled = false) },
        fallbackProvider = { systemSelector },
      )

    assertEquals(first.proxies, selector.select(URI("https://api.github.com")))
    systemSelector = second
    assertTrue(selector.select(URI("https://api.github.com")).first().type() != Proxy.Type.HTTP)
    assertEquals(second.proxies, selector.select(URI("https://api.github.com")))
  }

  @Test
  fun `dynamic selector falls back to direct when the system selector throws`() {
    val throwing =
      object : ProxySelector() {
        override fun select(uri: URI): List<Proxy> = throw IllegalStateException("broken selector")

        override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) = Unit
      }
    val selector =
      DynamicProxySelector(
        configProvider = { NetworkProxyConfig(enabled = false) },
        fallbackProvider = { throwing },
      )
    assertEquals(listOf(Proxy.NO_PROXY), selector.select(URI("https://api.github.com")))
  }

  @Test
  fun `dynamic selector falls back to direct when the system selector returns empty`() {
    val empty = RecordingProxySelector(proxies = emptyList())
    val selector =
      DynamicProxySelector(
        configProvider = { NetworkProxyConfig(enabled = false) },
        fallbackProvider = { empty },
      )
    assertEquals(listOf(Proxy.NO_PROXY), selector.select(URI("https://api.github.com")))
  }

  private class RecordingProxySelector(
    val proxies: List<Proxy> =
      listOf(Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("system", 1080))),
  ) : ProxySelector() {
    var selectCalls = 0

    override fun select(uri: URI): List<Proxy> {
      selectCalls++
      return proxies
    }

    override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) = Unit
  }
}
