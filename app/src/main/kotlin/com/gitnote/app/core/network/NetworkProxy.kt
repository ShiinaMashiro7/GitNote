package com.gitnote.app.core.network

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/** App 内 HTTP 代理配置；只影响本 App 的 OkHttp 请求，不修改系统代理。 */
data class NetworkProxyConfig(
  val enabled: Boolean = false,
  val host: String = "",
  val port: Int = 0,
) {
  /**
   * 转为 OkHttp 可用的 HTTP 代理；未启用或地址无效时返回 null（回退系统 ProxySelector）。
   * 不在这里做 DNS 解析，避免在主线程/设置保存时阻塞；实际连接时由 OkHttp 解析。
   */
  fun toHttpProxy(): Proxy? {
    if (!enabled) return null
    if (NetworkProxyRules.validate(host, port) != null) return null
    val socketAddress = InetSocketAddress.createUnresolved(NetworkProxyRules.normalizeHost(host), port)
    return Proxy(Proxy.Type.HTTP, socketAddress)
  }
}

object NetworkProxyRules {
  /** 仅接受主机名 / IPv4 / IPv6（可带方括号）；不包含协议、路径、端口。 */
  fun normalizeHost(host: String): String {
    val trimmed = host.trim()
    return if (trimmed.startsWith("[") && trimmed.endsWith("]")) trimmed.substring(1, trimmed.length - 1) else trimmed
  }

  /** 返回中文原因；null 表示合法。 */
  fun validate(host: String, port: Int): String? {
    val value = host.trim()
    if (value.isEmpty()) return "代理主机不能为空"
    if (value.length > 260) return "代理主机过长"
    if ("://" in value) return "代理主机只填域名或 IP，不要包含 http:// 或 https://"
    if (value.any { it.isWhitespace() || it in "/?#@" }) return "代理主机格式无效"
    val unwrapped = if (value.startsWith("[") && value.endsWith("]")) value.substring(1, value.length - 1) else value
    if (unwrapped.isEmpty()) return "代理主机格式无效"
    val allowed = unwrapped.all { ch ->
      ch.isLetterOrDigit() || ch == '.' || ch == '-' || ch == ':' || ch == '_'
    }
    if (!allowed) return "代理主机格式无效（只支持域名、IPv4 或 IPv6）"
    if (unwrapped.contains(':')) {
      // IPv6：至少一个十六进制数字/冒号，且不能包含多个连续的非法字符；简单拒绝明显错误的值。
      if (unwrapped.count { it == ':' } < 2 || unwrapped.any { it !in "0123456789abcdefABCDEF:." }) {
        return "IPv6 地址格式无效"
      }
      if (!unwrapped.any { it in "0123456789abcdefABCDEF" }) return "IPv6 地址格式无效"
    } else {
      if (unwrapped.any { ch -> ch == ':' }) return "代理主机格式无效"
      if (value.any { it == '[' || it == ']' }) return "代理主机格式无效"
    }
    if (port !in 1..65535) return "端口必须在 1–65535 之间"
    return null
  }
}

/**
 * OkHttp 的动态代理选择器：每次选路时读取最新配置，因此设置保存后无需重建 OkHttpClient。
 *
 * - 启用且配置合法：所有请求走配置的 HTTP 代理（HTTPS 由 OkHttp 发起 CONNECT）。
 * - 未启用/配置非法：回退 [fallback]（系统默认代理），保持 App 原有“跟随系统代理”的行为。
 */
class DynamicProxySelector(
  private val configProvider: () -> NetworkProxyConfig,
  private val fallback: ProxySelector? = ProxySelector.getDefault(),
) : ProxySelector() {
  override fun select(uri: URI): List<Proxy> {
    val configured = configProvider().toHttpProxy()
    if (configured != null) return listOf(configured)
    return fallback?.select(uri)?.takeIf { it.isNotEmpty() } ?: listOf(Proxy.NO_PROXY)
  }

  override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) {
    fallback?.connectFailed(uri, sa, ioe)
  }
}
