package app.product.session14.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@Configuration
@EnableJpaRepositories(basePackages = "app.product.session14.repository")
public class HibernateConfig {
	// Spring Boot automatically configures JPA/Hibernate
	// EntityManagerFactory and other JPA beans are auto-configured
	// based on application.properties settings
}
