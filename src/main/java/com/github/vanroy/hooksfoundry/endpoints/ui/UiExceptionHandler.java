package com.github.vanroy.hooksfoundry.endpoints.ui;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponse;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

import java.io.IOException;

/**
 * Errors of the console pages (not found, bad parameters, ...) are rendered by the error page
 * ({@code error.jte}) rather than as problem details: those are for the REST API. Ordered first so
 * that Spring Boot's global problem details handler does not get them.
 * <p>
 * The status is handed to the servlet container, whose error dispatch content-negotiates: HTML
 * for browsers, JSON otherwise.
 */
@ControllerAdvice(assignableTypes = {RootUiController.class, SubscriptionUiController.class, DeliveryUiController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
class UiExceptionHandler {

    /**
     * {@code ResponseStatusException} (not found), Spring MVC's own errors (missing parameter, unsupported
     * method, ...) and malformed path variables or parameters (an id that is not a UUID, an unknown status).
     */
    @ExceptionHandler({ErrorResponseException.class, ServletException.class, TypeMismatchException.class})
    void error(Exception e, HttpServletResponse response) throws IOException {
        int status;
        if (e instanceof ErrorResponse errorResponse) {
            status = errorResponse.getStatusCode().value();
        } else if (e instanceof TypeMismatchException) {
            status = HttpStatus.BAD_REQUEST.value();
        } else {
            status = HttpStatus.INTERNAL_SERVER_ERROR.value();
        }
        response.sendError(status);
    }
}
