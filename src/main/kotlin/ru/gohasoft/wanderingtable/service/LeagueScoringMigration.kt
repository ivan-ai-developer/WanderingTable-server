package ru.gohasoft.wanderingtable.service

import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/** ddl-auto=update adds columns but leaves the original PostgreSQL enum check intact. */
@Component
class LeagueScoringMigration(private val jdbc: JdbcTemplate) : ApplicationRunner {
    @Transactional
    override fun run(args: ApplicationArguments) {
        val legacy = jdbc.queryForObject(
            """
            select exists (
                select 1 from pg_constraint
                where conrelid = 'leagues'::regclass and contype = 'c'
                  and conname = 'leagues_scoring_strategy_check'
                  and pg_get_constraintdef(oid) like '%LEVEL_WEIGHTED%'
                  and pg_get_constraintdef(oid) not like '%PROGRESSIVE%'
            )
            """.trimIndent(),
            Boolean::class.java
        )
        if (legacy == true) {
            jdbc.execute(
                """
                alter table leagues drop constraint leagues_scoring_strategy_check,
                    add constraint leagues_scoring_strategy_check
                    check (scoring_strategy in ('LEVEL_WEIGHTED', 'PROGRESSIVE', 'CLASSIC'))
                """.trimIndent()
            )
        }
    }
}
