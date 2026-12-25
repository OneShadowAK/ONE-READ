plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.sqldelight) apply false
}

// Align transitive Bouncy Castle artifacts (e.g. from pdfbox-android) onto a single jdk18on 1.80 line
// so Android dex/R8 never hits duplicate org.bouncycastle.* class collisions.
subprojects {
    configurations.configureEach {
        resolutionStrategy.dependencySubstitution {
            substitute(module("org.bouncycastle:bcprov-jdk15to18"))
                .using(module("org.bouncycastle:bcprov-jdk18on:1.80"))
            substitute(module("org.bouncycastle:bcpkix-jdk15to18"))
                .using(module("org.bouncycastle:bcpkix-jdk18on:1.80"))
            substitute(module("org.bouncycastle:bcutil-jdk15to18"))
                .using(module("org.bouncycastle:bcutil-jdk18on:1.80"))
        }
    }
}
