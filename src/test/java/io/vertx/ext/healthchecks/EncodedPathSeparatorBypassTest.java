package io.vertx.ext.healthchecks;

import io.vertx.core.Vertx;
import io.vertx.core.http.HttpClient;
import io.vertx.core.http.HttpClientResponse;
import io.vertx.core.http.HttpMethod;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.Router;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.jayway.awaitility.Awaitility.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;

/**
 * Checks that a request path hiding a path separator in an encoded form cannot reach a health check
 * guarded by a route the request path does not match.
 */
@RunWith(Parameterized.class)
public class EncodedPathSeparatorBypassTest {

  @Parameterized.Parameters(name = "{0}")
  public static Iterable<String> payloads() {
    return Arrays.asList(
      // encoded slash
      "/mnt/%2Fsomedir/something.html",
      "/mnt/%2fsomedir/something.html",
      "/mnt/somedir%2Fsomething.html",
      // encoded backslash
      "/mnt/%5Csomedir/something.html",
      "/mnt/%5csomedir/something.html",
      "/mnt/somedir%5Csomething.html",
      // raw backslash
      "/mnt/somedir\\something.html",
      // dot segments only appearing after decoding
      "/mnt/x/..%2Fsomedir/something.html",
      "/mnt/x%2F..%2Fsomedir/something.html",
      "/mnt/x/..%5Csomedir/something.html",
      "/mnt/x/%2E%2E%2Fsomedir/something.html"
    );
  }

  private final String payload;

  private Vertx vertx;
  private HttpClient client;

  public EncodedPathSeparatorBypassTest(String payload) {
    this.payload = payload;
  }

  @Before
  public void setUp() {
    vertx = Vertx.vertx();
    HealthChecks healthChecks = HealthChecks.create(vertx);
    healthChecks.register("somedir/something.html", promise ->
      promise.complete(Status.OK(new JsonObject().put("data", "secret health"))));
    Router router = Router.router(vertx);
    router.route("/mnt/somedir/*").handler(rc -> rc.fail(403));
    router.route("/mnt/*").handler(HealthCheckHandler.createWithHealthChecks(healthChecks));
    AtomicBoolean done = new AtomicBoolean();
    vertx.createHttpServer()
      .requestHandler(router)
      .listen(8080, ar -> done.set(ar.succeeded()));
    await().untilAtomic(done, is(true));
    client = vertx.createHttpClient();
  }

  @After
  public void tearDown() throws Exception {
    CountDownLatch latch = new CountDownLatch(1);
    vertx.close(v -> latch.countDown());
    latch.await(20, TimeUnit.SECONDS);
  }

  @Test
  public void testSecretCheckCannotBeReached() throws Exception {
    String body = client.request(HttpMethod.GET, 8080, "localhost", payload)
      .compose(req -> req.send().compose(HttpClientResponse::body))
      .toCompletionStage()
      .toCompletableFuture()
      .get(10, TimeUnit.SECONDS)
      .toString();
    assertThat(body).doesNotContain("secret health");
  }
}
