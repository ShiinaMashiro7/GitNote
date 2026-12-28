package com.gitnote.app.core.common

/**
 * GitHub 头像地址工具（纯 JVM，无 Android 依赖，可直接单测）。
 *
 * 头像走 `https://github.com/{login}.png?size={size}`，无需调用 GitHub API，
 * GitHub 会重定向到 avatars.githubusercontent.com；Coil/OkHttp 默认跟随重定向。
 */

private const val GITHUB_AVATAR_BASE_URL = "https://github.com"

/** 默认头像边长（像素），与列表/详情里的小头像尺寸匹配。 */
private const val DEFAULT_AVATAR_SIZE = 200

/**
 * GitHub 用户名规则：1..39 个字符，只允许字母、数字和连字符，
 * 不能以连字符开头或结尾，也不能出现连续连字符。
 * 用严格校验避免把任意字符串拼进 URL 路径。
 */
private val GITHUB_LOGIN_REGEX = Regex("^[A-Za-z0-9](?:[A-Za-z0-9]|-(?=[A-Za-z0-9])){0,38}$")

/**
 * 根据 GitHub login 构造无需 API 的公开头像地址。
 *
 * @param login GitHub 用户名；两端空白会被忽略，大小写原样保留。
 * @param size 请求的头像边长（像素），默认 200。
 * @return 合法 login 返回 `https://github.com/{login}.png?size={size}`，否则返回 null。
 */
fun githubAvatarUrl(login: String, size: Int = DEFAULT_AVATAR_SIZE): String? {
  val normalized = login.trim()
  if (!GITHUB_LOGIN_REGEX.matches(normalized)) return null
  return "$GITHUB_AVATAR_BASE_URL/$normalized.png?size=$size"
}
