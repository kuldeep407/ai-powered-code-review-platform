package com.example.codereview.controller;

import org.springframework.boot.autoconfigure.condition.ConditionalOnResource;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Forwards React Router SPA paths to index.html when static frontend assets
 * are bundled inside classpath:/static (e.g. unified Railway Docker build).
 */
@Controller
@ConditionalOnResource(resources = "classpath:/static/index.html")
public class SpaController {

    @GetMapping({
            "/",
            "/login",
            "/register",
            "/dashboard",
            "/repositories",
            "/repositories/{id}",
            "/pull-requests",
            "/pull-requests/{id}",
            "/reviews",
            "/reviews/{id}",
            "/team",
            "/profile",
            "/settings"
    })
    public String forwardToIndex() {
        return "forward:/index.html";
    }
}
