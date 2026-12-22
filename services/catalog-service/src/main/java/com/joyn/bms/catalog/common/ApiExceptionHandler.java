package com.joyn.bms.catalog.common;

import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Renders errors as RFC 9457 ProblemDetail JSON. The base class already maps validation failures
 * (400) and ResponseStatusException (e.g. 404) to ProblemDetail; extend here for custom exceptions.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {}
