#!/usr/bin/env bash
set -euo pipefail
umask 077

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
OUTPUT="$ROOT/.run/gitnote-release.jks"
ALIAS="gitnote"
DNAME="CN=GitNote, OU=Android, O=GitNote, C=CN"
VALIDITY=10000
LOCAL_PROPS="${GITNOTE_LOCAL_PROPERTIES:-$ROOT/local.properties}"
WRITE_LOCAL_PROPERTIES=1
RUNTIME="${CONTAINER_RUNTIME:-docker}"
PLATFORM="${GITNOTE_CONTAINER_PLATFORM:-linux/amd64}"
IMAGE="${GITNOTE_BUILDER_IMAGE:-gitnote-android-builder:36}"
HTTP_PROXY_VALUE="${GITNOTE_HTTP_PROXY:-${http_proxy:-${HTTP_PROXY:-}}}"
HTTPS_PROXY_VALUE="${GITNOTE_HTTPS_PROXY:-${https_proxy:-${HTTPS_PROXY:-}}}"
NO_PROXY_VALUE="${GITNOTE_NO_PROXY:-${no_proxy:-${NO_PROXY:-}}}"

usage() {
  cat <<'EOF'
用法: ./scripts/generate-release-keystore.sh [选项]

生成供 release APK 使用的自签名发布密钥库（PKCS12，RSA 2048），并写入
本地未入库的 local.properties。已有密钥库时脚本会拒绝覆盖，避免发布签名
身份意外改变。

选项:
  --output PATH       密钥库输出路径，默认 .run/gitnote-release.jks
  --alias NAME        密钥别名，默认 gitnote
  --dname NAME        证书主体，默认 CN=GitNote, OU=Android, O=GitNote, C=CN
  --validity DAYS     证书有效期天数，默认 10000
  --no-local-config   只生成密钥库和配置项，不修改 local.properties
  -h, --help          显示帮助

环境变量:
  GITNOTE_KEYSTORE_PASSWORD   非交互提供密钥库口令；未设置时交互输入
  CONTAINER_RUNTIME           没有宿主 keytool 时使用的容器运行时，默认 docker
  GITNOTE_BUILDER_IMAGE       没有宿主 keytool 时使用的构建镜像
  GITNOTE_LOCAL_PROPERTIES    要更新的本地配置文件路径
  GITNOTE_HTTP_PROXY          HTTP 代理；默认回退 http_proxy / HTTP_PROXY
  GITNOTE_HTTPS_PROXY         HTTPS 代理；默认回退 https_proxy / HTTPS_PROXY
  GITNOTE_NO_PROXY            不走代理的地址列表；默认回退 no_proxy / NO_PROXY
EOF
}

while (($# > 0)); do
  case "$1" in
    --output)
      [[ $# -ge 2 ]] || { echo "错误：--output 需要路径参数。" >&2; exit 2; }
      OUTPUT="$2"
      shift 2
      ;;
    --alias)
      [[ $# -ge 2 ]] || { echo "错误：--alias 需要参数。" >&2; exit 2; }
      ALIAS="$2"
      shift 2
      ;;
    --dname)
      [[ $# -ge 2 ]] || { echo "错误：--dname 需要参数。" >&2; exit 2; }
      DNAME="$2"
      shift 2
      ;;
    --validity)
      [[ $# -ge 2 ]] || { echo "错误：--validity 需要天数。" >&2; exit 2; }
      VALIDITY="$2"
      shift 2
      ;;
    --no-local-config)
      WRITE_LOCAL_PROPERTIES=0
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "错误：未知参数 '$1'。" >&2
      usage >&2
      exit 2
      ;;
  esac
done

if [[ "$OUTPUT" != /* ]]; then
  OUTPUT="$ROOT/$OUTPUT"
fi
if [[ "$LOCAL_PROPS" != /* ]]; then
  LOCAL_PROPS="$ROOT/$LOCAL_PROPS"
fi
if [[ -z "$ALIAS" || -z "$DNAME" ]]; then
  echo "错误：--alias 和 --dname 不能为空。" >&2
  exit 2
fi
if ! [[ "$VALIDITY" =~ ^[0-9]+$ ]] || ((VALIDITY < 1)); then
  echo "错误：--validity 必须是正整数天数。" >&2
  exit 2
fi

if [[ -e "$OUTPUT" ]]; then
  echo "错误：密钥库已存在：$OUTPUT" >&2
  echo "为避免改变发布签名身份，脚本不会覆盖已有密钥库。确需重新生成时请先自行备份并移走原文件。" >&2
  exit 1
fi

password="${GITNOTE_KEYSTORE_PASSWORD:-}"
if [[ -z "$password" ]]; then
  if [[ ! -t 0 ]]; then
    echo "错误：非交互环境请通过 GITNOTE_KEYSTORE_PASSWORD 提供密钥库口令。" >&2
    exit 1
  fi
  read -rsp "设置发布密钥库口令（至少 6 位）: " password
  printf '\n'
  read -rsp "再次输入口令: " password_confirm
  printf '\n'
  if [[ "$password" != "$password_confirm" ]]; then
    echo "错误：两次输入的口令不一致。" >&2
    exit 1
  fi
fi
if (( ${#password} < 6 )); then
  echo "错误：密钥库口令至少需要 6 位。" >&2
  exit 1
fi
if [[ "$password" == *$'\n'* || "$password" =~ ^[[:space:]] || "$password" =~ [[:space:]]$ ]]; then
  echo "错误：密钥库口令不能包含换行或以空白开头/结尾。" >&2
  exit 1
fi

OUT_DIR="$(dirname -- "$OUTPUT")"
OUT_NAME="$(basename -- "$OUTPUT")"
mkdir -p "$OUT_DIR"
chmod 700 "$OUT_DIR" 2>/dev/null || true
TMP_NAME=".gitnote-keystore.$$"
TMP_KS="$OUT_DIR/$TMP_NAME"
trap 'rm -f "$TMP_KS"' EXIT

escaped_password="${password//\\/\\\\}"
export GITNOTE_KEYSTORE_PASSWORD="$password"
unset password password_confirm 2>/dev/null || true

keytool_args=(
  -genkeypair
  -storetype PKCS12
  -alias "$ALIAS"
  -keyalg RSA
  -keysize 2048
  -validity "$VALIDITY"
  -dname "$DNAME"
  -storepass:env GITNOTE_KEYSTORE_PASSWORD
  -keypass:env GITNOTE_KEYSTORE_PASSWORD
)

echo "正在生成发布密钥库：$OUTPUT"
if command -v keytool >/dev/null 2>&1; then
  keytool "${keytool_args[@]}" -keystore "$TMP_KS"
elif command -v "$RUNTIME" >/dev/null 2>&1; then
  if [[ "${GITNOTE_SKIP_IMAGE_BUILD:-0}" != "1" ]] && ! "$RUNTIME" image inspect "$IMAGE" >/dev/null 2>&1; then
    build_proxy_args=()
    if [[ -n "$HTTP_PROXY_VALUE" ]]; then
      build_proxy_args+=(--build-arg "HTTP_PROXY=$HTTP_PROXY_VALUE" --build-arg "http_proxy=$HTTP_PROXY_VALUE")
    fi
    if [[ -n "$HTTPS_PROXY_VALUE" ]]; then
      build_proxy_args+=(--build-arg "HTTPS_PROXY=$HTTPS_PROXY_VALUE" --build-arg "https_proxy=$HTTPS_PROXY_VALUE")
    fi
    if [[ -n "$NO_PROXY_VALUE" ]]; then
      build_proxy_args+=(--build-arg "NO_PROXY=$NO_PROXY_VALUE" --build-arg "no_proxy=$NO_PROXY_VALUE")
    fi
    "$RUNTIME" build --platform "$PLATFORM" \
      "${build_proxy_args[@]}" \
      --file "$ROOT/docker/Dockerfile" --tag "$IMAGE" "$ROOT/docker"
  fi
  "$RUNTIME" run --rm --platform "$PLATFORM" --user "$(id -u):$(id -g)" \
    -v "$OUT_DIR:/keystore-out" \
    -e GITNOTE_KEYSTORE_PASSWORD \
    "$IMAGE" keytool "${keytool_args[@]}" -keystore "/keystore-out/$TMP_NAME"
else
  echo "错误：找不到 keytool，也没有可用的容器运行时 '$RUNTIME'。请安装 JDK 17+ 或 Docker。" >&2
  exit 1
fi

mv -- "$TMP_KS" "$OUTPUT"
chmod 600 "$OUTPUT"

if [[ "$OUTPUT" == "$ROOT/"* ]]; then
  store_file="${OUTPUT#"$ROOT"/}"
else
  store_file="$OUTPUT"
fi
store_file="${store_file//\\/\\\\}"

cat <<EOF

发布密钥库已生成：$OUTPUT
别名：$ALIAS

请同时备份密钥库文件和口令。丢失后无法覆盖升级已签名的安装包；更换签名身份后，
已安装旧签名版本的用户只能卸载后重新安装。
EOF

if ((WRITE_LOCAL_PROPERTIES)); then
  if [[ ! -f "$LOCAL_PROPS" ]]; then
    : > "$LOCAL_PROPS"
  fi
  set_property() {
    local file="$1" key="$2" value="$3" tmp
    tmp="$(mktemp "${file}.tmp.XXXXXX")"
    awk -v key="$key" -v val="$value" '
      index($0, key "=") == 1 {
        if (!done) { print key "=" val; done = 1 }
        next
      }
      { print }
      END { if (!done) print key "=" val }
    ' "$file" > "$tmp"
    mv -- "$tmp" "$file"
  }
  set_property "$LOCAL_PROPS" "gitnote.releaseStoreFile" "$store_file"
  set_property "$LOCAL_PROPS" "gitnote.releaseKeyAlias" "$ALIAS"
  set_property "$LOCAL_PROPS" "gitnote.releaseStorePassword" "$escaped_password"
  set_property "$LOCAL_PROPS" "gitnote.releaseKeyPassword" "$escaped_password"
  chmod 600 "$LOCAL_PROPS"
  echo "已更新本地配置：$LOCAL_PROPS（未入库）"
else
  cat <<EOF

请将以下配置项填入 local.properties（该文件不入库）：
gitnote.releaseStoreFile=$store_file
gitnote.releaseKeyAlias=$ALIAS
gitnote.releaseStorePassword=<生成时输入的口令>
gitnote.releaseKeyPassword=<生成时输入的口令>
EOF
fi
