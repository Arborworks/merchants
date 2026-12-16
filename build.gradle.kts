// merchants for arbor, built on its public API only. Same compiler rules as
// arbor: --release 21, -Xlint:all -Werror, reproducible jar. No third-party dependencies.
plugins { java }

sourceSets {
    main {
        java.setSrcDirs(listOf("src"))
        resources.setSrcDirs(listOf("resources"))
    }
    test {
        java.setSrcDirs(emptyList<String>())
        resources.setSrcDirs(emptyList<String>())
    }
}

// Substituted by the included arbor build (settings.gradle.kts).
dependencies {
    compileOnly("dev.danielstephenson.arbor:api")
    // The economy mod's classes (its EconomyApi); the mod is a runtime dependency (depends=economy), never bundled.
    // ECONOMY_REPO (env) or -PeconomyRepo=PATH: a built economy checkout; default ../economy next to this repo.
    val economyRepo = providers.gradleProperty("economyRepo").orNull ?: System.getenv("ECONOMY_REPO") ?: "../economy"
    compileOnly(files("$economyRepo/build/classes/java/main"))
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
}

tasks.jar {
    archiveFileName.set("merchants.jar")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
