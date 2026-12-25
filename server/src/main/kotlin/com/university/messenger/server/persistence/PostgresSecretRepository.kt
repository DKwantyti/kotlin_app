package com.university.messenger.server.persistence

class PostgresSecretRepository : SecretRepository {
    override fun getOrCreate(name: String, create: () -> String): String = DatabaseFactory.transaction { sql ->
        sql.update("INSERT INTO server_secrets (name, value) VALUES (?, ?) ON CONFLICT (name) DO NOTHING", name, create())
        checkNotNull(sql.one("SELECT value FROM server_secrets WHERE name = ?", name) { it.getString(1) })
    }
}
