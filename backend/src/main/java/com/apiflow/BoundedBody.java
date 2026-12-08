package com.apiflow;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.Flow;

/** Cancels the HTTP subscription as soon as the response exceeds the byte budget. */
final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {

  private final CompletableFuture<byte[]> future = new CompletableFuture<>();
  private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
  private Flow.Subscription subscription;
  private final int limit;

  BoundedBody(int limit) {
    this.limit = limit;
  }

  public CompletionStage<byte[]> getBody() {
    return future;
  }

  public void onSubscribe(Flow.Subscription s) {
    subscription = s;
    s.request(1);
  }

  public void onNext(List<ByteBuffer> chunks) {
    try {
      for (ByteBuffer b : chunks) {
        if (buffer.size() + b.remaining() > limit) {
          subscription.cancel();
          future.completeExceptionally(
            new IllegalArgumentException("响应超过 1 MiB 限制")
          );
          return;
        }
        byte[] bytes = new byte[b.remaining()];
        b.get(bytes);
        buffer.writeBytes(bytes);
      }
      subscription.request(1);
    } catch (Exception e) {
      subscription.cancel();
      future.completeExceptionally(e);
    }
  }

  public void onError(Throwable error) {
    future.completeExceptionally(error);
  }

  public void onComplete() {
    future.complete(buffer.toByteArray());
  }
}
