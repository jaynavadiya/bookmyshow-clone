package com.joyn.bms.payment.common;

import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Renders errors as RFC 9457 ProblemDetail JSON (also maps ResponseStatusException, e.g. 404). */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {}
