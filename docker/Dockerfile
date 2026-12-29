# Android build environment for GitNote. Project sources are mounted at runtime.
FROM eclipse-temurin:17-jdk-jammy AS jdk17
FROM eclipse-temurin:21-jdk-jammy

ARG ANDROID_CMD_TOOLS_VERSION=24.0
ARG ANDROID_CMD_TOOLS_BUILD=17093898
ARG ANDROID_CMD_TOOLS_SHA1=004febf4fc1c08a429c3a8bb9811ce5b48c69652

LABEL gitnote.android-cmdline-tools="${ANDROID_CMD_TOOLS_VERSION}" \
      gitnote.android-platform="android-36" \
      gitnote.android-build-tools="36.0.0"

ENV ANDROID_HOME=/opt/android-sdk \
    ANDROID_SDK_ROOT=/opt/android-sdk \
    LANG=C.UTF-8 \
    LC_ALL=C.UTF-8 \
    GRADLE_OPTS="-Dorg.gradle.java.installations.auto-download=false -Dorg.gradle.java.installations.paths=/opt/java/17"

RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates curl unzip git \
 && rm -rf /var/lib/apt/lists/*

# Keep the Gradle runtime on JDK 21 and provide JDK 17 for the project toolchain.
COPY --from=jdk17 /opt/java/openjdk /opt/java/17

RUN set -eux; \
    mkdir -p /opt/android-sdk/cmdline-tools /opt/android-sdk/licenses; \
    curl -fsSL -o /tmp/cmdline-tools.zip "https://dl.google.com/android/repository/commandlinetools-linux-${ANDROID_CMD_TOOLS_BUILD}_latest.zip"; \
    echo "${ANDROID_CMD_TOOLS_SHA1}  /tmp/cmdline-tools.zip" | sha1sum -c -; \
    unzip -q /tmp/cmdline-tools.zip -d /opt/android-sdk/cmdline-tools; \
    mv /opt/android-sdk/cmdline-tools/cmdline-tools /opt/android-sdk/cmdline-tools/latest; \
    rm /tmp/cmdline-tools.zip; \
    yes | /opt/android-sdk/cmdline-tools/latest/bin/sdkmanager --sdk_root=/opt/android-sdk --licenses > /dev/null; \
    /opt/android-sdk/cmdline-tools/latest/bin/sdkmanager --sdk_root=/opt/android-sdk "platforms;android-36" "build-tools;36.0.0" "platform-tools" > /dev/null; \
    test -x /opt/android-sdk/build-tools/36.0.0/aapt2; \
    rm -rf /opt/android-sdk/.temp /opt/android-sdk/.downloadIntermediates /root/.android/cache

ENV PATH="/opt/android-sdk/cmdline-tools/latest/bin:/opt/android-sdk/platform-tools:${PATH}"

WORKDIR /workspace
CMD ["./gradlew", "--no-daemon", "--console=plain"]
