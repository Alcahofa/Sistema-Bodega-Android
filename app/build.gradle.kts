plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.google.secrets)
    alias(libs.plugins.google.services)
}

secrets {
    propertiesFileName = "secrets.properties"
    defaultPropertiesFileName = "local.defaults.properties"
}

android {
    namespace = "com.example.sqlite"
    testBuildType = "phase2Test"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.sqlite"
        minSdk = 30
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        create("phase2Test") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".phase2test"
        }
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

// La variante aislada de instrumentación usa el applicationId .phase2test, que no está
// registrado en Firebase. Los tests actuales no abren la pantalla Firebase; la app debug
// normal sí procesa google-services.json para com.example.sqlite.
tasks.configureEach {
    if (name == "processPhase2TestGoogleServices") {
        enabled = false
    }
}

dependencies {
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.database)
    implementation(libs.paho.mqtt.client)
    implementation(libs.work.runtime)
    implementation(libs.activity.ktx)
    implementation(libs.appcompat)
    implementation(libs.constraintlayout)
    implementation(libs.code.scanner)
    implementation(libs.play.services.maps)
    implementation(libs.material)
    testImplementation(libs.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
}
