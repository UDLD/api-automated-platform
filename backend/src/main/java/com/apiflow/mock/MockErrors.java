package com.apiflow.mock;

import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@org.springframework.core.annotation.Order(-1)
@RestControllerAdvice(
  assignableTypes = { MockAdminController.class, MockRuntimeController.class }
)
public class MockErrors {

  @ExceptionHandler(Exception.class)
  public ResponseEntity<?> error(Exception e) {
    HttpStatus s =
      e instanceof org.springframework.security.access.AccessDeniedException
        ? HttpStatus.FORBIDDEN
        : e instanceof NoSuchElementException
          ? HttpStatus.NOT_FOUND
          : e instanceof
                org.springframework.dao.OptimisticLockingFailureException ||
              e instanceof
                org.springframework.dao.DataIntegrityViolationException
            ? HttpStatus.CONFLICT
            : e instanceof IllegalArgumentException ||
                e instanceof
                  org.springframework.http.converter.HttpMessageNotReadableException
              ? HttpStatus.BAD_REQUEST
              : HttpStatus.INTERNAL_SERVER_ERROR;
    String message =
      s == HttpStatus.INTERNAL_SERVER_ERROR
        ? "Mock 服务内部异常"
        : s == HttpStatus.CONFLICT
          ? "记录冲突：可能已更新或方法/路径重复"
          : e.getMessage();
    return ResponseEntity.status(s).body(
      Map.of("message", message == null ? s.getReasonPhrase() : message)
    );
  }
}
