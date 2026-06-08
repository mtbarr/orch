plugins {
    kotlin("jvm") version "2.3.10"
    id("com.google.devtools.ksp") version "2.3.9"
    application
}

group = "io.github.mtbarr.orch"
version = "1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")

    implementation("io.github.cdimascio:dotenv-kotlin:6.5.1")

    implementation("com.google.adk:google-adk-kotlin-core:0.2.0")
    ksp("com.google.adk:google-adk-kotlin-processor:0.2.0")

    // JDA & JDA-ktx
    implementation("net.dv8tion:JDA:6.4.1")
    implementation("club.minnced:jda-ktx:0.14.2")
    runtimeOnly("org.slf4j:slf4j-simple:2.0.17")

    // Kotlinx Coroutines Reactor (usado pelo JDA-KTX)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-reactor:1.8.1")

    // BSON Document (parsing JSON das APIs Groq/Gemini)
    implementation("org.mongodb:bson:4.10.2")

    // MongoDB Driver (persistência)
    implementation("org.mongodb:mongodb-driver-sync:5.3.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
}

kotlin {
    jvmToolchain(25)
}

application {
    mainClass.set("io.github.mtbarr.orch.MainKt")
}

tasks.test {
    useJUnitPlatform()
}
