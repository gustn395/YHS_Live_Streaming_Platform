package com.yhs.livestreaming.global.security.manage;

import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 관리 화면 오류 처리기({@link ManageExceptionResolver})를 MVC 예외 처리기 목록 맨 앞에 둔다(G-D021, BC-D036).
 * 보안 필터 단계의 401·403·503도 같은 목록({@code handlerExceptionResolver})을 거치므로 한 곳에서 관리 경로를 가른다.
 */
@Configuration(proxyBeanMethods = false)
public class ManageWebConfig implements WebMvcConfigurer {

    @Override
    public void extendHandlerExceptionResolvers(List<HandlerExceptionResolver> resolvers) {
        resolvers.add(0, new ManageExceptionResolver());
    }
}
