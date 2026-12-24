plugins {
    id("net.fabricmc.fabric-loom") version "1.19.7"
}

val minecraftVersion = providers.gradleProperty("minecraft_version").get()
val meteorVersion = providers.gradleProperty("meteor_version").get()
val loaderVersion = providers.gradleProperty("loader_version").get()
val modVersion = providers.gradleProperty("mod_version").get()

group = "dg4l"
version = modVersion

base {
    archivesName = "chestutils"
}

repositories {
    maven {
        name = "meteor-maven"
        url = uri("https://maven.meteordev.org/releases")
    }
    maven {
        name = "meteor-maven-snapshots"
        url = uri("https://maven.meteordev.org/snapshots")
    }
    mavenCentral()
}

dependencies {
    minecraft("com.mojang:minecraft:$minecraftVersion")
    implementation("net.fabricmc:fabric-loader:$loaderVersion")

    // Meteor is its own jar in the mods folder and brings Orbit etc. with it.
    compileOnly("meteordevelopment:meteor-client:$meteorVersion") {
        isTransitive = false
    }
    compileOnly("meteordevelopment:orbit:0.2.4")
}

java {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 25
    options.encoding = "UTF-8"
}

// Compile against the same widened Minecraft as Meteor, which applies this at runtime.
val chestUtilsAccessWidener = if (minecraftVersion.startsWith("26.4")) {
    "meteor-client-26.4.1.classtweaker"
} else {
    "meteor-client-26.3.classtweaker"
}

loom {
    accessWidenerPath = file("access-wideners/$chestUtilsAccessWidener")
}

tasks.processResources {
    val props = mapOf("version" to project.version)
    inputs.properties(props)
    filesMatching("fabric.mod.json") {
        expand(props)
    }
}

tasks.jar {
    from(rootProject.file("LICENSE")) {
        rename { "LICENSE_chestutils" }
    }
}
