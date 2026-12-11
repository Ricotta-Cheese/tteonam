import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// ───────── Firebase 연결 대상 ─────────
// 기본값: 실제 클라우드 프로젝트(tteonam). app/google-services.json의 값을 BuildConfig로 넣는다.
// 로컬 Firebase 에뮬레이터를 쓰려면 local.properties에 아래 줄을 추가한다(개인 설정, 커밋하지 않음).
//   tteonam.firebase=emulator
//   tteonam.firebase.emulatorHost=10.0.2.2   (선택, 기본 10.0.2.2 = AVD에서 본 PC)
val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val useFirebaseEmulator = localProps.getProperty("tteonam.firebase", "cloud") == "emulator"
val firebaseEmulatorHost = localProps.getProperty("tteonam.firebase.emulatorHost", "10.0.2.2")

// google-services.json은 Gradle 플러그인 없이 직접 읽는다(AGP 버전과 무관하게 동작).
@Suppress("UNCHECKED_CAST")
val firebaseCloud: Map<String, String> = run {
    val file = file("google-services.json")
    if (!file.exists()) return@run emptyMap()
    val json = groovy.json.JsonSlurper().parse(file) as Map<String, Any?>
    val project = json["project_info"] as Map<String, Any?>
    val client = (json["client"] as List<Map<String, Any?>>).first { c ->
        val info = (c["client_info"] as Map<String, Any?>)["android_client_info"] as Map<String, Any?>
        info["package_name"] == "com.example.tteonam"
    }
    val clientInfo = client["client_info"] as Map<String, Any?>
    val apiKey = (client["api_key"] as List<Map<String, Any?>>).first()["current_key"] as String
    // Google 로그인용 웹 클라이언트 ID(client_type 3). 콘솔에서 Google 로그인을 켜기 전 파일이면 비어 있다.
    val webClientId = (client["oauth_client"] as? List<Map<String, Any?>>).orEmpty()
        .firstOrNull { (it["client_type"] as? Number)?.toInt() == 3 }
        ?.get("client_id") as? String ?: ""
    mapOf(
        "projectId" to project["project_id"] as String,
        "storageBucket" to project["storage_bucket"] as String,
        "gcmSenderId" to project["project_number"] as String,
        "appId" to clientInfo["mobilesdk_app_id"] as String,
        "apiKey" to apiKey,
        "webClientId" to webClientId,
    )
}

fun quoted(value: String?): String = "\"" + (value ?: "") + "\""

android {
    namespace = "com.example.tteonam"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.tteonam"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Google Maps API 키: local.properties에 MAPS_API_KEY=... (개인 키, 커밋하지 않음) → 매니페스트 ${MAPS_API_KEY}
        manifestPlaceholders["MAPS_API_KEY"] = localProps.getProperty("MAPS_API_KEY", "")

        buildConfigField("String", "FIREBASE_PROJECT_ID", quoted(firebaseCloud["projectId"]))
        buildConfigField("String", "FIREBASE_APP_ID", quoted(firebaseCloud["appId"]))
        buildConfigField("String", "FIREBASE_API_KEY", quoted(firebaseCloud["apiKey"]))
        buildConfigField("String", "FIREBASE_STORAGE_BUCKET", quoted(firebaseCloud["storageBucket"]))
        buildConfigField("String", "FIREBASE_GCM_SENDER_ID", quoted(firebaseCloud["gcmSenderId"]))
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", quoted(firebaseCloud["webClientId"]))
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        debug {
            // [병합 전] buildConfigField("boolean", "USE_FIREBASE_EMULATOR", "true")
            // [병합 전] buildConfigField("String", "FIREBASE_EMULATOR_HOST", "\"10.0.2.2\"")
            buildConfigField("boolean", "USE_FIREBASE_EMULATOR", useFirebaseEmulator.toString())
            buildConfigField("String", "FIREBASE_EMULATOR_HOST", quoted(firebaseEmulatorHost))
        }
        release {
            buildConfigField("boolean", "USE_FIREBASE_EMULATOR", "false")
            buildConfigField("String", "FIREBASE_EMULATOR_HOST", "\"\"")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    viewBinding { enable = true }

    // 단위 테스트에서 android.util.Log 등 안드로이드 API는 아무 일도 하지 않게 한다(TnLog 호출 허용).
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.activity.ktx)
    implementation(libs.appcompat)
    implementation(libs.constraintlayout)
    implementation(libs.material)

    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.storage)
    implementation(libs.firebase.functions)

    // Google 로그인(Credential Manager → Firebase Auth)
    implementation(libs.credentials)
    implementation(libs.credentials.play.services.auth)
    implementation(libs.googleid)

    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.livedata)

    // [병합 전] implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    // 촬영(CameraX)·위치·임시 저장(Room)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.play.services.location)
    implementation(libs.room.runtime)
    annotationProcessor(libs.room.compiler)

    // 이미지 배치
    implementation("com.github.bumptech.glide:glide:4.16.0")

    // 초대 QR 생성·스캔
    implementation(libs.zxing.android.embedded)

    testImplementation(libs.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)

    // fragment, recyclerview 옆으로 넘기기(PhotoDetailActivity)
    implementation("androidx.viewpager2:viewpager2:1.1.0")

    // 사진 확대 축소(PhotoDetailActivity)
    implementation("io.getstream:photoview:1.0.2")
    implementation("io.getstream:photoview-dialog:1.0.2")

    // 사진 지도(PhotoMapActivity)
    implementation("com.google.android.gms:play-services-maps:20.1.0")
    implementation("com.google.maps.android:android-maps-utils:3.11.2")
// [병합 전] //    camerax
// [병합 전]     var camerax_version = "1.7.0-rc01"
// [병합 전]     implementation("androidx.camera:camera-core:${camerax_version}")
// [병합 전]     implementation("androidx.camera:camera-camera2:${camerax_version}")
// [병합 전]     implementation("androidx.camera:camera-lifecycle:${camerax_version}")
// [병합 전]     implementation("androidx.camera:camera-video:${camerax_version}")
// [병합 전]     implementation("androidx.camera:camera-view:${camerax_version}")
// [병합 전]     implementation("androidx.camera:camera-mlkit-vision:${camerax_version}")
// [병합 전]     implementation("androidx.camera:camera-extensions:${camerax_version}")
// [병합 전] //    play service location
// [병합 전]     implementation("com.google.android.gms:play-services-location:21.4.0")
// [병합 전] //    ml kit (앱과 함께 번들로 묶기)
// [병합 전]     // Use this dependency to bundle the model with your app
// [병합 전]     implementation("com.google.mlkit:image-labeling:17.0.9")
// [병합 전]     // Firebase BoM · auth · firestore 는 위 libs.firebase.* 로 이미 선언 (merge-test에서 중복 제거)
// [병합 전]     // When using the BoM, don't specify versions in Firebase dependencies
// [병합 전]     implementation("com.google.firebase:firebase-analytics")
// [병합 전]     // Add the dependencies for any other desired Firebase products
// [병합 전]     // https://firebase.google.com/docs/android/setup#available-libraries
// [병합 전]     // Add the dependency for the Firebase Authentication library
// [병합 전]     // When using the BoM, you don't specify versions in Firebase library dependencies
// [병합 전]     // Also add the dependencies for the Credential Manager libraries and specify their versions
// [병합 전]     implementation("androidx.credentials:credentials:1.3.0")
// [병합 전]     implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
// [병합 전]     implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
// [병합 전]     // Add the dependency for the Cloud Storage library
// [병합 전]     // When using the BoM, you don't specify versions in Firebase library dependencies
// [병합 전]     implementation("com.google.firebase:firebase-storage")
// [병합 전]     // FirebaseUI Storage only
// [병합 전]     implementation("com.firebaseui:firebase-ui-storage:9.0.0")
// [병합 전]     // For @GlideModule
// [병합 전]     annotationProcessor("com.github.bumptech.glide:compiler:4.16.0")
// [병합 전]     // room
// [병합 전]     val room_version = "2.8.5"
// [병합 전]     implementation("androidx.room:room-runtime:$room_version")
// [병합 전]     annotationProcessor("androidx.room:room-compiler:$room_version")
// [병합 전]     // Declare the dependency for the Cloud Firestore library
// [병합 전]     // When using the BoM, you don't specify versions in Firebase library dependencies
// [병합 전]     implementation("com.firebaseui:firebase-ui-firestore:9.0.0")
// [병합 전]     implementation("androidx.paging:paging-runtime:3.5.3")
}
