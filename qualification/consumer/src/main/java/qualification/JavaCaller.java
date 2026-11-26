package qualification;

import com.raygun.kotlin.CaptureResult;
import com.raygun.kotlin.RaygunClient;
import com.raygun.kotlin.RaygunClientKt;
import java.net.URI;
import kotlin.Unit;

/** Exercises the real Java surface, without assuming @JvmOverloads or Duration bridges. */
public final class JavaCaller {
    private JavaCaller() {}

    public static RaygunClient create(URI endpoint) {
        return RaygunClientKt.RaygunClient("local-qualification-dummy-java", builder -> {
            builder.setEndpoint(endpoint);
            builder.setRelease("java-consumer");
            return Unit.INSTANCE;
        });
    }

    public static void capture(RaygunClient client) {
        if (client.capture(new IllegalStateException("java-published-artifact")) != CaptureResult.ACCEPTED) {
            throw new AssertionError("Java capture was not accepted");
        }
    }
}
