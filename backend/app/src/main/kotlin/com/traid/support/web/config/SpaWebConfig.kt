package com.traid.support.web.config

import org.springframework.context.annotation.Configuration
import org.springframework.core.io.ClassPathResource
import org.springframework.core.io.Resource
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import org.springframework.web.servlet.resource.PathResourceResolver

/**
 * 빌드한 화면(classpath:/static, bootJar에 들어간다)을 내놓는다. 파일이 없고 확장자도 없는 /api·/actuator 밖의 GET은
 * index.html로 보내서 React 라우터 주소를 새로고침해도 열린다. 정적 파일도 LocalOnlyApiFilter를 그대로 거친다.
 */
@Configuration
class SpaWebConfig : WebMvcConfigurer {
    override fun addResourceHandlers(registry: ResourceHandlerRegistry) {
        registry
            .addResourceHandler("/**")
            .addResourceLocations("classpath:/static/")
            .resourceChain(true)
            .addResolver(SpaResolver())
    }

    /** 리소스 핸들러는 빈 경로("/")를 받지 않아서 루트만 따로 index.html로 넘긴다. */
    override fun addViewControllers(registry: ViewControllerRegistry) {
        registry.addViewController("/").setViewName("forward:/index.html")
    }

    private class SpaResolver : PathResourceResolver() {
        override fun getResource(
            resourcePath: String,
            location: Resource,
        ): Resource? {
            val found = super.getResource(resourcePath, location)
            if (found != null) return found
            val first = resourcePath.substringBefore('/')
            val last = resourcePath.substringAfterLast('/')
            if (first == "api" || first == "actuator" || '.' in last) return null
            return ClassPathResource("static/index.html").takeIf { it.exists() }
        }
    }
}
