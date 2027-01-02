plugins {
    id("com.android.application") version "8.5.2" apply false
    id("com.android.library") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
}

// مطلوب من ملف البناء الخاص بمكتبة LibretroDroid
extra.set("kotlin_version", "2.0.21")
