plugins {
    kotlin("jvm")
    id("org.jlleitschuh.gradle.ktlint")
    `java-library`
}

dependencies {
    api("ch.qos.logback:logback-classic:1.6.8")
    implementation("net.logstash.logback:logstash-logback-encoder:9.0")
}
