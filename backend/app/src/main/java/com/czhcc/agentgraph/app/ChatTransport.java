package com.czhcc.agentgraph.app;

import io.agentscope.core.model.transport.*;
import reactor.core.publisher.Flux;

import static io.agentscope.core.model.transport.TransportConstants.*;

// Some OpenAI-compatible gateways ignore stream=true and return one JSON completion.
// Read the SDK transport's raw lines so either response works without a second model request.
enum ChatTransport implements HttpTransport {
    INSTANCE;

    @Override public HttpResponse execute(HttpRequest request) {
        return HttpTransportFactory.getDefault().execute(request);
    }

    @Override public Flux<String> stream(HttpRequest request) {
        var lines = HttpRequest.builder().url(request.getUrl()).method(request.getMethod())
                .headers(request.getHeaders()).header(STREAM_FORMAT_HEADER, STREAM_FORMAT_NDJSON)
                .body(request.getBody()).build();
        return HttpTransportFactory.getDefault().stream(lines)
                .map(String::strip)
                .filter(line -> !line.isEmpty())
                .switchOnFirst((first, body) -> first.hasValue() && first.get().startsWith("{")
                        ? body.collect(java.util.stream.Collectors.joining()).flux()
                        : body.filter(line -> line.startsWith("data:"))
                              .map(line -> line.substring(5).strip())
                              .filter(line -> !line.isEmpty()));
    }

    @Override public void close() { /* The SDK owns the shared transport. */ }
}
