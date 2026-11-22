package com.clientflow.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * When deployed, Spring also serves the built React app, so there is one app and one URL.
 * Refreshing /portal/invoices must return index.html. React Router then shows the right page.
 */
@Controller
class ReactPages {

    @GetMapping({"/admin/**", "/manager/**", "/portal/**", "/invite"})
    String page() {
        return "forward:/index.html";
    }
}
