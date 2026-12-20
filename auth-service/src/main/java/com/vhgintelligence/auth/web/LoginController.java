package com.vhgintelligence.auth.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Serves the local-user sign-in form for the gateway's authorization-code flow. */
@Controller
public class LoginController {

    private static final Logger log = LoggerFactory.getLogger(LoginController.class);

    @GetMapping("/login")
    public String login(CsrfToken csrfToken,
                        @RequestParam(name = "error", required = false) String error,
                        Model model) {
        boolean failed = error != null;
        model.addAttribute("csrfParameter", csrfToken.getParameterName());
        model.addAttribute("csrfToken", csrfToken.getToken());
        model.addAttribute("loginFailed", failed);
        log.info("Rendering local login page: loginFailed={}", failed);
        return "login";
    }
}
