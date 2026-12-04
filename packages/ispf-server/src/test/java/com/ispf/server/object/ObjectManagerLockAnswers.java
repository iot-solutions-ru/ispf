package com.ispf.server.object;

import java.util.concurrent.ConcurrentHashMap;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

/**
 * Mockito's {@link ObjectManager} returns null from {@code lockForVariable}. Production never does.
 */
public final class ObjectManagerLockAnswers {

    private ObjectManagerLockAnswers() {
    }

    public static void install(ObjectManager objectManager) {
        ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();
        lenient().when(objectManager.lockForVariable(any(), any())).thenAnswer(invocation ->
                locks.computeIfAbsent(
                        invocation.getArgument(0) + "|" + invocation.getArgument(1),
                        ignored -> new Object()));
    }
}
