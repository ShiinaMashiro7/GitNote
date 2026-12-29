#!/usr/bin/env bash
set -euo pipefail
umask 077

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
RUNTIME="${CONTAINER_RUNTIME:-docker}"
IMAGE="${GITNOTE_BUILDER_IMAGE:-gitnote-android-builder:36}"
PLATFORM="${GITNOTE_CONTAINER_PLATFORM:-linux/amd64}"
CACHE_ROOT="${GITNOTE_CONTAINER_CACHE:-${XDG_CACHE_HOME:-$HOME/.cache}/gitnote-build}"

# Explicit GITNOTE_* values win; otherwise follow the standard environment.
HTTP_PROXY_VALUE="${GITNOTE_HTTP_PROXY:-${http_proxy:-${HTTP_PROXY:-}}}"
HTTPS_PROXY_VALUE="${GITNOTE_HTTPS_PROXY:-${https_proxy:-${HTTPS_PROXY:-}}}"
NO_PROXY_VALUE="${GITNOTE_NO_PROXY:-${no_proxy:-${NO_PROXY:-}}}"

usage() {
  cat <<'EOF'
用法: ./scripts/container-build.sh <命令> [参数...]

命令:
  debug    构建 debug APK（按 ABI 拆分，并保留 universal APK）
  release  构建 release APK（按 ABI 拆分，并保留 universal APK）
  test     运行 JVM 单元测试
  lint     运行 lint
  check    运行 JVM 单元测试与 lint
  clean    执行 Gradle clean
  shell    进入构建容器
  gradle   执行任意 Gradle 参数，例如：gradle :app:assembleDebug --info

环境变量:
  CONTAINER_RUNTIME            容器运行时，默认 docker
  GITNOTE_CONTAINER_PLATFORM   容器平台，默认 linux/amd64
  GITNOTE_CONTAINER_CACHE      构建缓存目录，默认 ~/.cache/gitnote-build
  GITNOTE_BUILDER_IMAGE        镜像名，默认 gitnote-android-builder:36
  GITNOTE_SKIP_IMAGE_BUILD=1   跳过镜像构建/检查
  GITNOTE_LOCAL_PROPERTIES     指定容器使用的本机配置来源文件
  GITNOTE_HTTP_PROXY           HTTP 代理；默认回退 http_proxy / HTTP_PROXY
  GITNOTE_HTTPS_PROXY          HTTPS 代理；默认回退 https_proxy / HTTPS_PROXY
  GITNOTE_NO_PROXY             不走代理的地址列表；默认回退 no_proxy / NO_PROXY

镜像只在不存在或 docker/Dockerfile 发生变化时重建；项目源码不参与镜像层，
修改代码不会触发镜像重建。代理会用于镜像构建以及容器内 Gradle 下载。

说明:
  首次运行会自动构建镜像；项目目录挂载到容器内 /workspace，产物直接写入
  app/build/outputs。新克隆的仓库不需要 local.properties 即可构建；本机的
  可选配置只从仓库外挂载，不写入镜像。未提供发布签名时 release 使用本机
  debug 签名，可直接安装，但不代表官方发布签名。
EOF
}

command="${1:-help}"
if [[ "$command" == "-h" || "$command" == "--help" || "$command" == "help" ]]; then
  usage
  exit 0
fi
shift || true

gradle_args=()
case "$command" in
  debug) gradle_args=(:app:assembleDebug) ;;
  release) gradle_args=(:app:assembleRelease) ;;
  test) gradle_args=(:app:testDebugUnitTest) ;;
  lint) gradle_args=(:app:lintDebug) ;;
  check) gradle_args=(:app:testDebugUnitTest :app:lintDebug) ;;
  clean) gradle_args=(clean) ;;
  shell) ;;
  gradle)
    if (($# == 0)); then
      echo "错误：gradle 命令后需要至少一个 Gradle 参数。" >&2
      usage >&2
      exit 2
    fi
    ;;
  *)
    echo "未知命令：$command" >&2
    usage >&2
    exit 2
    ;;
esac

if ! command -v "$RUNTIME" >/dev/null 2>&1; then
  echo "错误：找不到容器运行时 '$RUNTIME'。请先安装 Docker，或通过 CONTAINER_RUNTIME 指定其他兼容运行时。" >&2
  exit 1
fi

work_dir="$(mktemp -d "${TMPDIR:-/tmp}/gitnote-container.XXXXXX")"
trap 'rm -rf "$work_dir"' EXIT
props_file="$work_dir/local.properties"
mount_local_properties=0

if [[ -n "${GITNOTE_LOCAL_PROPERTIES:-}" ]]; then
  if [[ ! -f "$GITNOTE_LOCAL_PROPERTIES" ]]; then
    echo "错误：GITNOTE_LOCAL_PROPERTIES 指向的文件不存在：$GITNOTE_LOCAL_PROPERTIES" >&2
    exit 1
  fi
  cp "$GITNOTE_LOCAL_PROPERTIES" "$props_file"
  mount_local_properties=1
elif [[ -f "$ROOT/local.properties" ]]; then
  cp "$ROOT/local.properties" "$props_file"
  mount_local_properties=1
fi

if ((mount_local_properties)); then
  # Host sdk.dir is invalid inside the image; replace it and keep the rest private.
  sed '/^[[:space:]]*sdk\.dir[[:space:]]*=/d' "$props_file" > "$props_file.tmp"
  {
    cat "$props_file.tmp"
    printf '\nsdk.dir=/opt/android-sdk\n'
  } > "$props_file"
  rm -f "$props_file.tmp"
  chmod 600 "$props_file"
fi

mkdir -p \
  "$CACHE_ROOT/gradle" \
  "$CACHE_ROOT/android" \
  "$CACHE_ROOT/home" \
  "$CACHE_ROOT/tmp"

write_gradle_proxy_init() {
  local init_dir="$CACHE_ROOT/gradle/init.d"
  local init_file="$init_dir/gitnote-proxy.gradle"
  mkdir -p "$init_dir"
  cat > "$init_file.tmp.$$" <<'EOF'
// Managed by scripts/container-build.sh. Reads normalized proxy env inside the container.
def nonProxy = System.getenv('no_proxy') ?: System.getenv('NO_PROXY')
if (nonProxy) {
    def patterns = nonProxy.split(',').collect { it.trim() }.findAll { it }
        .collect { it.startsWith('.') ? '*' + it : it }.join('|')
    if (patterns) {
        System.setProperty('http.nonProxyHosts', patterns)
        System.setProperty('https.nonProxyHosts', patterns)
    }
}
EOF
  mv "$init_file.tmp.$$" "$init_file"
  chmod 600 "$init_file"
}
write_gradle_proxy_init

build_proxy_args=()
if [[ -n "$HTTP_PROXY_VALUE" ]]; then
  build_proxy_args+=(
    --build-arg "HTTP_PROXY=$HTTP_PROXY_VALUE"
    --build-arg "http_proxy=$HTTP_PROXY_VALUE"
  )
fi
if [[ -n "$HTTPS_PROXY_VALUE" ]]; then
  build_proxy_args+=(
    --build-arg "HTTPS_PROXY=$HTTPS_PROXY_VALUE"
    --build-arg "https_proxy=$HTTPS_PROXY_VALUE"
  )
fi
if [[ -n "$NO_PROXY_VALUE" ]]; then
  build_proxy_args+=(
    --build-arg "NO_PROXY=$NO_PROXY_VALUE"
    --build-arg "no_proxy=$NO_PROXY_VALUE"
  )
fi

gradle_proxy_opts=()
add_gradle_proxy() {
  local scheme="$1" url="$2"
  [[ -n "$url" ]] || return 0
  local scheme_part="http"
  if [[ "$url" == *"://"* ]]; then scheme_part="${url%%://*}"; fi
  case "$scheme_part" in
    http|https) ;;
    *)
      echo "警告：Gradle 仅配置 HTTP/HTTPS 代理，已跳过 $scheme 代理地址。" >&2
      return 0
      ;;
  esac
  local without_scheme="$url"
  if [[ "$without_scheme" == *"://"* ]]; then without_scheme="${without_scheme#*://}"; fi
  local authority="${without_scheme%%/*}"
  local userinfo="" hostport="$authority"
  if [[ "$authority" == *@* ]]; then
    userinfo="${authority%@*}"
    hostport="${authority##*@}"
  fi
  local host="" port=""
  if [[ "$hostport" == \[*\]* ]]; then
    host="${hostport%%]*}"
    host="${host#[}"
    local rest="${hostport#*]}"
    [[ "$rest" == :* ]] && port="${rest#:}"
  else
    host="${hostport%%:*}"
    [[ "$hostport" == *:* ]] && port="${hostport##*:}"
  fi
  if [[ -z "$port" ]]; then
    if [[ "$scheme_part" == "https" ]]; then port=443; else port=80; fi
  fi
  if [[ -z "$host" || ! "$port" =~ ^[0-9]+$ ]]; then
    echo "警告：无法解析 $scheme 代理地址，已跳过 Gradle 代理配置。" >&2
    return 0
  fi
  gradle_proxy_opts+=("-D${scheme}.proxyHost=${host}" "-D${scheme}.proxyPort=${port}")
  if [[ -n "$userinfo" ]]; then
    local proxy_user="${userinfo%%:*}" proxy_pass=""
    [[ "$userinfo" == *:* ]] && proxy_pass="${userinfo#*:}"
    gradle_proxy_opts+=("-D${scheme}.proxyUser=${proxy_user}" "-D${scheme}.proxyPassword=${proxy_pass}")
  fi
}
add_gradle_proxy http "$HTTP_PROXY_VALUE"
add_gradle_proxy https "$HTTPS_PROXY_VALUE"

hash_text() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum | awk '{print $1}'
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 | awk '{print $1}'
  elif command -v openssl >/dev/null 2>&1; then
    openssl dgst -sha256 | awk '{print $NF}'
  else
    cksum | awk '{print $1 "-" $2}'
  fi
}

if [[ "${GITNOTE_SKIP_IMAGE_BUILD:-0}" != "1" ]]; then
  image_fingerprint="$({
    printf 'platform=%s\n' "$PLATFORM"
    cat "$ROOT/docker/Dockerfile"
  } | hash_text)"
  fingerprint_file="$CACHE_ROOT/image.fingerprint"
  image_ready=0
  if "$RUNTIME" image inspect "$IMAGE" >/dev/null 2>&1 &&
    [[ -f "$fingerprint_file" ]] &&
    [[ "$(cat "$fingerprint_file")" == "$image_fingerprint" ]]; then
    image_ready=1
  fi
  if ((image_ready == 0)); then
    # The build context is only docker/; application code is never sent to the
    # image build and therefore cannot invalidate cached image layers.
    "$RUNTIME" build --platform "$PLATFORM" \
      "${build_proxy_args[@]}" \
      --file "$ROOT/docker/Dockerfile" --tag "$IMAGE" "$ROOT/docker"
    printf '%s\n' "$image_fingerprint" > "$fingerprint_file"
  fi
fi

run_args=(
  run --rm
  --platform "$PLATFORM"
  --user "$(id -u):$(id -g)"
  -v "$ROOT:/workspace"
  -v "$CACHE_ROOT/gradle:/cache/gradle"
  -v "$CACHE_ROOT/android:/cache/android"
  -v "$CACHE_ROOT/home:/cache/home"
  -v "$CACHE_ROOT/tmp:/cache/tmp"
  -e HOME=/cache/home
  -e GRADLE_USER_HOME=/cache/gradle
  -e ANDROID_USER_HOME=/cache/android
  -e TMPDIR=/cache/tmp
  -w /workspace
)

if ((mount_local_properties)); then
  run_args+=(-v "$props_file:/workspace/local.properties:ro")
fi

if ((${#gradle_proxy_opts[@]} > 0)); then
  # Keep the Gradle runtime toolchain options in sync with docker/Dockerfile.
  export GRADLE_OPTS="-Dorg.gradle.java.installations.auto-download=false -Dorg.gradle.java.installations.paths=/opt/java/17 ${gradle_proxy_opts[*]}"
  run_args+=(-e GRADLE_OPTS)
fi
if [[ -n "$HTTP_PROXY_VALUE" ]]; then
  export http_proxy="$HTTP_PROXY_VALUE" HTTP_PROXY="$HTTP_PROXY_VALUE"
  run_args+=(-e http_proxy -e HTTP_PROXY)
fi
if [[ -n "$HTTPS_PROXY_VALUE" ]]; then
  export https_proxy="$HTTPS_PROXY_VALUE" HTTPS_PROXY="$HTTPS_PROXY_VALUE"
  run_args+=(-e https_proxy -e HTTPS_PROXY)
fi
if [[ -n "$NO_PROXY_VALUE" ]]; then
  export no_proxy="$NO_PROXY_VALUE" NO_PROXY="$NO_PROXY_VALUE"
  run_args+=(-e no_proxy -e NO_PROXY)
fi

forward_env=(
  GITNOTE_GITHUB_CLIENT_ID
  GITNOTE_RELEASE_STORE_FILE
  GITNOTE_RELEASE_STORE_PASSWORD
  GITNOTE_RELEASE_KEY_ALIAS
  GITNOTE_RELEASE_KEY_PASSWORD
  GITNOTE_VERSION_NAME
  GITNOTE_VERSION_CODE
)
for name in "${forward_env[@]}"; do
  if [[ -v "$name" && -n "${!name}" ]]; then
    run_args+=(-e "$name")
  fi
done

if [[ "$command" == "shell" ]]; then
  if [[ -t 0 && -t 1 ]]; then
    run_args+=(-it)
  fi
  "$RUNTIME" "${run_args[@]}" "$IMAGE" bash
  exit $?
fi

if (($# > 0)); then
  gradle_args+=("$@")
fi

"$RUNTIME" "${run_args[@]}" "$IMAGE" \
  ./gradlew --no-daemon --console=plain "${gradle_args[@]}"
