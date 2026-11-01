package be.mazipro.janaza

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.scheduling.annotation.EnableScheduling

// Scheduling stays on for every task; each task has its own switch (the hourly job: janaza.retention.scheduling-enabled).
@SpringBootApplication
@EnableScheduling
class JanazaApplication

fun main(args: Array<String>) {
    runApplication<JanazaApplication>(*args)
}
