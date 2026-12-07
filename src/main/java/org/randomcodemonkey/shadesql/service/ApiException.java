package org.randomcodemonkey.shadesql.service;

/** An error with an HTTP status, mapped to a JSON error response by the API layer. */
public class ApiException extends RuntimeException {

  private final int status;

  public ApiException(int status, String message) {
    super(message);
    this.status = status;
  }

  public static ApiException badRequest(String message) {
    return new ApiException(400, message);
  }

  public static ApiException notFound(String message) {
    return new ApiException(404, message);
  }

  public static ApiException conflict(String message) {
    return new ApiException(409, message);
  }

  public static ApiException failed(String message) {
    return new ApiException(500, message);
  }

  public int status() {
    return status;
  }
}
