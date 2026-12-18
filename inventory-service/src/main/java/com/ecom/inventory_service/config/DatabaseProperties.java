package com.ecom.inventory_service.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("spring.datasource")
public class DatabaseProperties {

    @NotBlank
    @Pattern(regexp = "^jdbc:postgresql://.+")
    private String url;

    @NotBlank
    @Pattern(regexp = "^(?!\\$\\{).+$")
    private String username;

    @NotBlank
    @Pattern(regexp = "^(?!\\$\\{).+$")
    private String password;

    @NotBlank
    private String driverClassName;

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getDriverClassName() {
        return driverClassName;
    }

    public void setDriverClassName(String driverClassName) {
        this.driverClassName = driverClassName;
    }
}
