package com.github.vanroy.hooksfoundry.endpoints.ui;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Entry points of the admin console.
 */
@Controller
class RootUiController {

    @GetMapping({"/", "/ui", "/ui/"})
    String home() {
        return "redirect:/ui/subscriptions";
    }
}
