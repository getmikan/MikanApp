// The app's own build logic: the task that writes the third-party notices the app carries
// (src/main/kotlin/ThirdPartyNotices.kt). Its tests: ./gradlew -p buildSrc test
plugins {
    `kotlin-dsl`
}

repositories {
    mavenCentral()
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
