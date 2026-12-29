package ru.gohasoft.wanderingtable.database.model.event

enum class EventStatus {
    /** Открыта запись. В лигу можно вступить и после старта до конца сезона. */
    PLANNED,
    IN_PROGRESS,
    FINISHED,
    /** Отменено. История сохраняется, запись не удаляется. */
    CANCELLED
}
