package be.mazipro.janaza.content

import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration

/** The settings of the content import and of the content API (M2-12). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ContentProperties::class)
class ContentConfiguration
