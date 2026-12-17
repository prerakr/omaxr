plugins { alias(libs.plugins.kotlin.jvm) }

kotlin { jvmToolchain(17) }

dependencies { testImplementation(libs.junit) }

tasks.test {
  systemProperty("owl.dirs", providers.gradleProperty("owlDirs").getOrElse(""))
  testLogging { showStandardStreams = true }
  outputs.upToDateWhen { false }
}
