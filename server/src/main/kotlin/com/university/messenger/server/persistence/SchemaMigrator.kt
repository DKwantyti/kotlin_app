package com.university.messenger.server.persistence

object SchemaMigrator {
    fun run() {
        val script = SchemaMigrator::class.java.getResourceAsStream("/schema.sql")
            ?.bufferedReader()
            ?.use { it.readText() }
            ?: error("schema.sql is missing from server resources")
        DatabaseFactory.transaction { it.executeScript(script) }
    }
}
