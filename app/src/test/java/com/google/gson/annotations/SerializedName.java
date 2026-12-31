package com.google.gson.annotations;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** Test-only stand-in for Gson's annotation (host classes are not on the JVM test classpath). */
@Retention(RetentionPolicy.RUNTIME)
public @interface SerializedName {
    String value();
}
