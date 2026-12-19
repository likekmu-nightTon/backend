package com.example.demo.common.month;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** month 검사기를 /api/v1/months/** 경로에 연결한다. */
@Configuration
public class MonthWebConfig implements WebMvcConfigurer {

    private final MonthPathInterceptor monthPathInterceptor;

    public MonthWebConfig(MonthPathInterceptor monthPathInterceptor) {
        this.monthPathInterceptor = monthPathInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(monthPathInterceptor).addPathPatterns("/api/v1/months/**");
    }
}
