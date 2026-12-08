package com.apiflow;

import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice
public class Errors {

  @ExceptionHandler(Exception.class)
  public ResponseEntity<?> error(Exception e) {
    HttpStatus status =
      e instanceof org.springframework.security.access.AccessDeniedException
        ? HttpStatus.FORBIDDEN
        : e instanceof
              org.springframework.web.servlet.resource.NoResourceFoundException ||
            e instanceof NoSuchElementException
          ? HttpStatus.NOT_FOUND
          : e instanceof
                org.springframework.dao.OptimisticLockingFailureException
            ? HttpStatus.CONFLICT
            : e instanceof IllegalArgumentException ||
                e instanceof
                  org.springframework.http.converter.HttpMessageNotReadableException
              ? HttpStatus.BAD_REQUEST
              : HttpStatus.INTERNAL_SERVER_ERROR;
    if (
      status == HttpStatus.INTERNAL_SERVER_ERROR
    ) org.slf4j.LoggerFactory.getLogger(Errors.class).error(
      "API execution error",
      e
    );
    String message =
      status == HttpStatus.INTERNAL_SERVER_ERROR
        ? "服务内部异常，请联系管理员"
        : e.getMessage();
    return ResponseEntity.status(status).body(
      Map.of(
        "code",
        status.name(),
        "message",
        message == null ? status.getReasonPhrase() : message,
        "traceId",
        UUID.randomUUID().toString()
      )
    );
  }
}
