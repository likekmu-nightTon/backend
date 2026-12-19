package com.example.demo.common.month;

import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * /api/v1/months/{month}/** 로 들어오는 모든 요청에서, 컨트롤러가 실행되기 전에 month 형식을 검사한다.
 * 그래서 A·B 컨트롤러가 각자 검사 코드를 넣지 않아도 된다.
 * 틀리면 Months.parse가 던진 예외를 전역 예외 처리기가 422 INVALID_DATE로 바꾼다.
 */
@Component
public class MonthPathInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Object vars = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (vars instanceof Map<?, ?> map && map.get("month") instanceof String month) {
            Months.parse(month);
        }
        return true;
    }
}
