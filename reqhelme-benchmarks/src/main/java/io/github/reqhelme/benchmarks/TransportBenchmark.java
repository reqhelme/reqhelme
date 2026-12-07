package io.github.reqhelme.benchmarks;

import io.github.reqhelme.client.ReqHelmeClient;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.annotations.Warmup;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Throughput and latency of the same ReqHelme pipeline over each transport, against a loopback
 * server. Run: {@code java -jar reqhelme-benchmarks/target/benchmarks.jar TransportBenchmark -prof gc}.
 * Loopback numbers compare transports; they are not production latency.
 */
@State(Scope.Benchmark)
@BenchmarkMode({Mode.Throughput, Mode.SampleTime})
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 3, time = 5)
@Measurement(iterations = 5, time = 10)
@Fork(1)
public class TransportBenchmark {

    @Param({"JDK", "OKHTTP"})
    public Transports transport;

    private LocalServer server;
    private ReqHelmeClient client;

    @Setup(Level.Trial)
    public void start() throws IOException {
        server = new LocalServer();
        client = transport.client(server.baseUrl(), Duration.ofSeconds(30));
    }

    @TearDown(Level.Trial)
    public void stop() {
        client.close();
        server.close();
    }

    @Benchmark
    @Threads(1)
    public String smallBodySingleThread() {
        return client.get().uri(LocalServer.SMALL).retrieve().body(String.class);
    }

    @Benchmark
    @Threads(64)
    public String smallBody64Threads() {
        return client.get().uri(LocalServer.SMALL).retrieve().body(String.class);
    }

    @Benchmark
    @Threads(16)
    public byte[] largeBody16Threads() {
        return client.get().uri(LocalServer.LARGE).retrieve().body(byte[].class);
    }
}
