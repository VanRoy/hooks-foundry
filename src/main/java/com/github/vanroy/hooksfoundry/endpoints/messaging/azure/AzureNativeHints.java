package com.github.vanroy.hooksfoundry.endpoints.messaging.azure;

import org.jspecify.annotations.Nullable;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.aot.hint.TypeReference;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.ImportRuntimeHints;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.util.ClassUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.List;

/**
 * GraalVM native image metadata of the Azure REST clients, which their libraries don't ship: azure-core
 * implements each generated service interface with a JDK proxy, reads the HTTP mapping from its method
 * annotations, and (de)serializes the models and headers reflectively.
 */
@Configuration(proxyBeanMethods = false)
@ImportRuntimeHints(AzureNativeHints.Registrar.class)
public class AzureNativeHints {

    /** Generated clients (service interfaces) and their models. */
    static final List<String> PACKAGES = List.of(
            "com.azure.storage.queue.implementation",
            "com.azure.storage.queue.implementation.models",
            "com.azure.storage.queue.models",
            "com.azure.messaging.servicebus.administration.implementation",
            "com.azure.messaging.servicebus.administration.implementation.models",
            "com.azure.messaging.servicebus.administration.models");

    static class Registrar implements RuntimeHintsRegistrar {

        @Override
        public void registerHints(RuntimeHints hints, @Nullable ClassLoader classLoader) {
            for (String packageName : PACKAGES) {
                for (String className : classes(classLoader, packageName)) {
                    hints.reflection().registerType(TypeReference.of(className),
                            MemberCategory.INVOKE_DECLARED_CONSTRUCTORS, MemberCategory.INVOKE_DECLARED_METHODS,
                            MemberCategory.INVOKE_PUBLIC_METHODS, MemberCategory.ACCESS_DECLARED_FIELDS);
                    if (isServiceInterface(className, classLoader)) {
                        hints.proxies().registerJdkProxy(TypeReference.of(className));
                    }
                }
            }
        }

        /** Every class of the package (nested ones included), scanned at build time so new ones are not missed. */
        private static List<String> classes(@Nullable ClassLoader classLoader, String packageName) {
            try {
                Resource[] resources = new PathMatchingResourcePatternResolver(classLoader)
                        .getResources("classpath*:" + packageName.replace('.', '/') + "/*.class");
                return Arrays.stream(resources)
                        .map(resource -> String.valueOf(resource.getFilename()))
                        .filter(file -> !file.equals("package-info.class") && !file.equals("module-info.class"))
                        .map(file -> packageName + "." + file.substring(0, file.length() - ".class".length()))
                        .toList();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        /** The generated interfaces that azure-core's RestProxy implements, e.g. {@code QueuesImpl$QueuesService}. */
        private static boolean isServiceInterface(String className, @Nullable ClassLoader classLoader) {
            if (!className.contains("$") || !className.endsWith("Service")) {
                return false;
            }
            try {
                return ClassUtils.forName(className, classLoader).isInterface();
            } catch (ClassNotFoundException | LinkageError e) {
                return false;
            }
        }
    }
}
