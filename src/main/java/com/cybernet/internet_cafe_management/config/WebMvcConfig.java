package com.cybernet.internet_cafe_management.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Cấu hình phục vụ file tĩnh (Static Resources) cho thư mục uploads/
 * Cho phép xem ảnh món ăn, QR receipt trực tiếp từ đường dẫn /uploads/**
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {
    private final Path uploadDir;

    public WebMvcConfig(@Value("${app.upload-directory}") String uploadDir) {
        this.uploadDir = Path.of(uploadDir).toAbsolutePath().normalize();
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String uploadPath = uploadDir.toUri().toString();

        registry.addResourceHandler("/uploads/**")
                .addResourceLocations(uploadPath.endsWith("/") ? uploadPath : uploadPath + "/")
                .resourceChain(false)
                .addResolver(new PathResourceResolver() {
                    @Override
                    protected Resource getResource(String resourcePath, Resource location) throws IOException {
                        if (!resourcePath.toLowerCase(Locale.ROOT).matches(".*\\.(jpe?g|png|webp|gif)")) {
                            return null;
                        }
                        return super.getResource(resourcePath, location);
                    }
                });
    }
}
