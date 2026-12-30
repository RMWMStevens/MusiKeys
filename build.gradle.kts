buildscript {
    dependencies {
        constraints {
            // AGP asks for versions with known security holes. Remove a line once AGP itself asks for a version
            // without the hole: Dependabot raises these past the first fixed version.
            classpath("org.bouncycastle:bcprov-jdk18on:1.87")
            classpath("org.bouncycastle:bcpkix-jdk18on:1.87")
            classpath("org.bouncycastle:bcutil-jdk18on:1.87")
            classpath("com.google.guava:guava:33.8.0-jre")
            classpath("org.bitbucket.b_c:jose4j:0.9.7")
            classpath("org.jdom:jdom2:2.0.6.1")
            classpath("org.apache.commons:commons-lang3:3.22.0")
        }
    }
}

plugins {
    id("com.android.application") version "9.5.3" apply false
}
