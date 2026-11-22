package com.clientflow.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class ApiException {
    private ApiException() {
    }

    public static ResponseStatusException notFound() {
        // 404, never 403: do not reveal that another agency's id exists.
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Not found");
    }

    public static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    public static ResponseStatusException gone() {
        return new ResponseStatusException(HttpStatus.GONE, "This invite link is invalid, used or expired");
    }

    public static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
