package com.github.vanroy.hooksfoundry.endpoints.apis;

import com.github.vanroy.hooksfoundry.domain.exceptions.InvalidDestinationException;
import com.github.vanroy.hooksfoundry.domain.exceptions.InvalidSigningKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Domain validation errors of the REST API, as RFC 9457 problem details.
 */
@RestControllerAdvice(assignableTypes = {SubscriptionController.class, DeliveryController.class})
class ApiExceptionHandler {

    @ExceptionHandler({InvalidSigningKeyException.class, InvalidDestinationException.class})
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, String.valueOf(e.getMessage()));
    }
}
