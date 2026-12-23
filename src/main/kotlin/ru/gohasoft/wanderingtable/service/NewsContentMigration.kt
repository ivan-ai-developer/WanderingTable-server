package ru.gohasoft.wanderingtable.service

import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/** Hibernate может считать varchar(255) и text совместимыми при ddl-auto=update. */
@Component
class NewsContentMigration(private val jdbc: JdbcTemplate) : ApplicationRunner {

    @Transactional
    override fun run(args: ApplicationArguments) {
        val limited = jdbc.queryForObject(
            """
            select exists (
                select 1 from information_schema.columns
                where table_schema = current_schema() and table_name = 'notes' and column_name = 'content'
                  and data_type = 'character varying' and character_maximum_length is not null
            )
            """.trimIndent(),
            Boolean::class.java
        )
        if (limited == true) {
            jdbc.execute("alter table notes alter column content type text")
        }
    }
}
