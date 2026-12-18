package ru.gohasoft.wanderingtable.service

import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.stereotype.Component

@Component
class ClubTableMigration(private val tables: ClubTableService) : ApplicationRunner {
    override fun run(args: ApplicationArguments) = tables.migrateLegacyBookings()
}
