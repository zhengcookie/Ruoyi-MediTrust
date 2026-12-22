package com.ruoyi.framework.config;

import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import com.ruoyi.common.config.RuoyiConfig;
import com.ruoyi.common.constant.Constants;
import com.ruoyi.framework.interceptor.RepeatSubmitInterceptor;

/**
 * 通用配置
 * 
 * @author ruoyi
 */
@Configuration
public class ResourcesConfig implements WebMvcConfigurer
{
    @Autowired
    private RepeatSubmitInterceptor repeatSubmitInterceptor;

    /**
     * Comma-separated allowed origins for CORS. No wildcard: credentials are enabled.
     * Override with MEDITRUST_CORS_ALLOWED_ORIGINS to include the public tunnel HTTPS origin.
     */
    static final String DEFAULT_ALLOWED_ORIGINS = "http://127.0.0.1:8088,http://localhost:8088";

    /** 唯一默认值来源是 DEFAULT_ALLOWED_ORIGINS；application.yml 只做空占位，不在两处重复写列表。 */
    @Value("${meditrust.cors.allowed-origins:}")
    private String allowedOrigins = DEFAULT_ALLOWED_ORIGINS;

    public void setAllowedOrigins(String allowedOrigins)
    {
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry)
    {
        /** 本地文件上传路径 */
        registry.addResourceHandler(Constants.RESOURCE_PREFIX + "/**")
                .addResourceLocations("file:" + RuoyiConfig.getProfile() + "/");

        /** swagger配置 */
        registry.addResourceHandler("/swagger-ui/**")
                .addResourceLocations("classpath:/META-INF/resources/webjars/springfox-swagger-ui/")
                .setCacheControl(CacheControl.maxAge(5, TimeUnit.HOURS).cachePublic());;
    }

    /**
     * 自定义拦截规则
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry)
    {
        registry.addInterceptor(repeatSubmitInterceptor).addPathPatterns("/**");
    }

    /**
     * 跨域配置
     */
    @Bean
    public CorsFilter corsFilter()
    {
        CorsConfiguration config = buildCorsConfiguration();
        // 添加映射路径，拦截一切请求
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        // 返回新的CorsFilter
        return new CorsFilter(source);
    }

    CorsConfiguration buildCorsConfiguration()
    {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowCredentials(true);
        // 设置访问源地址（显式来源，不使用通配符；凭证开启时 "*" 不安全）
        // 启动即拒绝任何含 "*" 的条目：addAllowedOriginPattern 会接受 "*" 并在带凭证时回显任意 Origin，
        // 等于悄悄恢复本配置要移除的无限制跨域策略。
        String origins = allowedOrigins == null || allowedOrigins.trim().isEmpty()
                ? DEFAULT_ALLOWED_ORIGINS : allowedOrigins;
        for (String origin : origins.split(","))
        {
            String trimmed = origin.trim();
            if (!trimmed.isEmpty())
            {
                if (trimmed.contains("*"))
                {
                    throw new IllegalArgumentException(
                            "meditrust.cors.allowed-origins must list explicit origins; wildcard entries are not allowed when credentials are enabled: " + trimmed);
                }
                config.addAllowedOriginPattern(trimmed);
            }
        }
        // 设置访问源请求头
        config.addAllowedHeader("*");
        // 设置访问源请求方法
        config.addAllowedMethod("*");
        // 有效期 1800秒
        config.setMaxAge(1800L);
        return config;
    }
}
