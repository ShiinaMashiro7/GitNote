# Android build environment for GitNote. Project sources are mounted at runtime.
FROM eclipse-temurin:17-jdk-jammy AS jdk17
FROM eclipse-temurin:21-jdk-jammy

ARG ANDROID_CMD_TOOLS_VERSION=24.0
ARG ANDROID_CMD_TOOLS_BUILD=17093898
ARG ANDROID_CMD_TOOLS_SHA1=004febf4fc1c08a429c3a8bb9811ce5b48c69652
ARG ANDROID_PLATFORM=36
ARG ANDROID_BUILD_TOOLS=36.0.0

# Build-time proxy settings. Docker exposes these to RUN steps only; they are
# not persisted as ENV in the final image.
ARG HTTP_PROXY
ARG HTTPS_PROXY
ARG NO_PROXY
ARG http_proxy
ARG https_proxy
ARG no_proxy

ENV ANDROID_HOME=/opt/android-sdk \
    ANDROID_SDK_ROOT=/opt/android-sdk \
    LANG=C.UTF-8 \
    LC_ALL=C.UTF-8 \
    GRADLE_OPTS="-Dorg.gradle.java.installations.auto-download=false -Dorg.gradle.java.installations.paths=/opt/java/17"

# Stable system packages: layer cache is reused while this RUN is unchanged.
RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates curl unzip git \
 && rm -rf /var/lib/apt/lists/*

# Keep the Gradle runtime on JDK 21 and provide JDK 17 for the project toolchain.
COPY --from=jdk17 /opt/java/openjdk /opt/java/17

# Split the SDK download from package installation so changing SDK packages
# does not re-download cmdline-tools.
RUN set -eux; \
    mkdir -p /opt/android-sdk/cmdline-tools /opt/android-sdk/licenses; \
    curl -fsSL -o /tmp/cmdline-tools.zip "https://dl.google.com/android/repository/commandlinetools-linux-${ANDROID_CMD_TOOLS_BUILD}_latest.zip"; \
    echo "${ANDROID_CMD_TOOLS_SHA1}  /tmp/cmdline-tools.zip" | sha1sum -c -; \
    unzip -q /tmp/cmdline-tools.zip -d /opt/android-sdk/cmdline-tools; \
    mv /opt/android-sdk/cmdline-tools/cmdline-tools /opt/android-sdk/cmdline-tools/latest; \
    rm /tmp/cmdline-tools.zip

# Platform/build-tools are cached independently of the download above.
RUN set -eux; \
    yes | /opt/android-sdk/cmdline-tools/latest/bin/sdkmanager --sdk_root=/opt/android-sdk --licenses > /dev/null; \
    /opt/android-sdk/cmdline-tools/latest/bin/sdkmanager --sdk_root=/opt/android-sdk \
      "platforms;android-${ANDROID_PLATFORM}" \
      "build-tools;${ANDROID_BUILD_TOOLS}" \
      "platform-tools" > /dev/null; \
    test -x "/opt/android-sdk/build-tools/${ANDROID_BUILD_TOOLS}/aapt2"; \
    rm -rf /opt/android-sdk/.temp /opt/android-sdk/.downloadIntermediates /root/.android/cache

# Keep metadata after cached build layers so changing an SDK ARG only affects
# the install layer, not the earlier system/JDK/cmdline-tools layers.
LABEL gitnote.android-cmdline-tools="${ANDROID_CMD_TOOLS_VERSION}" \
      gitnote.android-platform="android-${ANDROID_PLATFORM}" \
      gitnote.android-build-tools="${ANDROID_BUILD_TOOLS}"

ENV PATH="/opt/android-sdk/cmdline-tools/latest/bin:/opt/android-sdk/platform-tools:${PATH}"

WORKDIR /workspace
CMD ["./gradlew", "--no-daemon", "--console=plain"]
