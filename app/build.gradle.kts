plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

android {
    namespace = "spendwise.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "spendwise.app"
        // PDF text reading for Google Pay statements needs Android 11.
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

room { schemaDirectory("$projectDir/schemas") }

dependencies {
    implementation(libs.engine)
    implementation(libs.androidx.core)
    implementation(libs.coroutines.android)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.sqlite)
    implementation(libs.sqlcipher)
    implementation(libs.work.runtime)
    implementation(libs.biometric)
    implementation(libs.fragment)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)

    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.ext.junit)
    androidTestImplementation(libs.kotlin.test)
    androidTestImplementation(libs.coroutines.test)
    androidTestImplementation(libs.work.testing)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    debugImplementation(libs.compose.ui.test.manifest)
}

// Offline audit: the merged manifest of every build must not ask for the internet, and no analytics
// or crash-reporting library may be bundled.
androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar(Char::uppercase)
        val manifest = variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
        val runtime = configurations.named("${variant.name}RuntimeClasspath")
        val audit = tasks.register("verify${name}Offline") {
            group = "verification"
            description = "Fails if the ${variant.name} build can reach the network or bundles tracking libraries."
            inputs.file(manifest)
            val modules = runtime.map { c -> c.incoming.resolutionResult.allComponents.map { it.moduleVersion.toString() } }
            inputs.property("modules", modules)
            doLast {
                val text = manifest.get().asFile.readText()
                if ("android.permission.INTERNET" in text) throw GradleException("android.permission.INTERNET is in the merged manifest of ${variant.name}")
                val banned = listOf("firebase", "crashlytics", "analytics", "sentry", "bugsnag", "appcenter", "play-services-measurement")
                val found = modules.get().filter { m -> banned.any { m.contains(it, ignoreCase = true) } }
                if (found.isNotEmpty()) throw GradleException("Tracking libraries bundled in ${variant.name}: $found")
                logger.lifecycle("Offline audit passed for ${variant.name}: no INTERNET permission, no tracking libraries.")
            }
        }
        tasks.matching { it.name == "check" || it.name == "assemble$name" }.configureEach { dependsOn(audit) }
    }
}
