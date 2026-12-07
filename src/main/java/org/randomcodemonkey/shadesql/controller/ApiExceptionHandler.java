package org.randomcodemonkey.shadesql.controller;

import java.util.LinkedHashMap;
import java.util.Map;
import org.randomcodemonkey.shadesql.service.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps service failures to JSON error responses. */
@RestControllerAdvice
public class ApiExceptionHandler {

  private static final Logger LOGGER = LoggerFactory.getLogger(ApiExceptionHandler.class);

  @ExceptionHandler(ApiException.class)
  public ResponseEntity<Map<String, String>> api(ApiException e) {
    if (e.status() >= 500) {
      LOGGER.warn("request failed: {}", e.getMessage());
    }
    return body(e.status(), e.getMessage());
  }

  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<Map<String, String>> invalid(IllegalArgumentException e) {
    return body(HttpStatus.BAD_REQUEST.value(), e.getMessage());
  }

  private static ResponseEntity<Map<String, String>> body(int status, String message) {
    Map<String, String> body = new LinkedHashMap<>();
    body.put("message", message == null ? "request failed" : message);
    return ResponseEntity.status(status).body(body);
  }
}
