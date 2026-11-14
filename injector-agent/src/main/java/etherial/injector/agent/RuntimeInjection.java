package etherial.injector.agent;

import java.util.List;

record RuntimeInjection(String targetClass, String methodName, String methodDescriptor,
                        String at, String handlerClass, String handlerName,
                        String handlerDescriptor) {
    record Target(String className, List<RuntimeInjection> injections) {}
}
