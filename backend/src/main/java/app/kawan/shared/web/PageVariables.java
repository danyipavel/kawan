package app.kawan.shared.web;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;

/**
 * Makes {@link PageSupport} available to every Thymeleaf view (also the error page) as the variable
 * {@code kawanPage}: {@code ${kawanPage.sourceUrl}}, {@code ${kawanPage.date(someLocalDate)}}.
 */
@Configuration
class PageVariables {
    @Bean
    static BeanPostProcessor kawanPageVariables(org.springframework.beans.factory.ObjectProvider<PageSupport> pageSupport) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof ThymeleafViewResolver resolver) {
                    resolver.addStaticVariable("kawanPage", pageSupport.getObject());
                }
                return bean;
            }
        };
    }
}
