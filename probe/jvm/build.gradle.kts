plugins {
    kotlin("jvm") version "2.2.0"
    application
}
dependencies {
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")
}
kotlin { jvmToolchain(17) }
application { mainClass.set("VerifyKt") }
