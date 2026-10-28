package be.mazipro.janaza

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class JanazaApplication

fun main(args: Array<String>) {
    runApplication<JanazaApplication>(*args)
}
