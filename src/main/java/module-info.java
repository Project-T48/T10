module com.projectt48.T10 {
    requires transitive com.google.gson;
    requires com.google.zxing;
    requires com.google.zxing.javase;
    // static: needed to compile (T10StartupListener observes StartupEvent), optional at run time
    requires static io.quarkus.core;
    requires transitive jakarta.annotation;
    requires transitive jakarta.cdi;
    requires transitive jakarta.servlet;
    requires transitive java.logging;
    requires transitive java.sql;
    requires transitive org.apache.commons.codec;
    requires logFacility;
    requires com.bastiaanjansen.otp;
    requires com.h2database;
    requires java.datatransfer;
    requires transitive com.projectt48.globalEncryptCore;
    requires com.projectt48.globalEncryptVector;
    requires com.zaxxer.hikari;
    // The tar.gz format of the archives (ArchiveFormat)
    requires org.apache.commons.compress;
    requires static org.jetbrains.annotations;
    requires com.webauthn4j.core;
    requires java.net.http;
    requires org.postgresql.jdbc;
    requires flyway.core;
    requires jakarta.validation;
    // static: optional at run time, one class speaks to it (mail.SmtpTransport)
    requires static jakarta.mail;

    exports com.projectt48.T10.api;
    exports com.projectt48.T10.models;
    exports com.projectt48.T10.records;
    exports com.projectt48.T10.interfaces;
    exports com.projectt48.T10.exceptions;
    exports com.projectt48.T10.enums;
    exports com.projectt48.T10.realm;
    // CommonDir names its folders
    exports com.projectt48.T10.projectfiles;
    // What T10's own projects share and no application needs
    exports com.projectt48.T10.internal to com.projectt48.T10.vaadin, com.projectt48.T10.rest;
    exports com.projectt48.T10.functions to com.google.gson, com.projectt48.T10.vaadin, com.projectt48.T10.rest;

    // The front end (T10-vaadin): T10's own pages are drawn there, on the same internals — and the
    // REST front (T10-rest), whose sessions go through the same rules
    exports com.projectt48.T10.spi to com.projectt48.T10.vaadin, com.projectt48.T10.rest;
    exports com.projectt48.T10.context to com.projectt48.T10.vaadin, com.projectt48.T10.rest;
    exports com.projectt48.T10.db to com.projectt48.T10.vaadin;
    exports com.projectt48.T10.mail to com.projectt48.T10.vaadin;
    exports com.projectt48.T10.policy to com.projectt48.T10.vaadin;
    exports com.projectt48.T10.security to com.projectt48.T10.vaadin, com.projectt48.T10.rest;
    exports com.projectt48.T10.service to com.projectt48.T10.vaadin;

    opens com.projectt48.T10.records to com.google.gson, com.projectt48.globalModel;
    opens com.projectt48.T10.internal to com.google.gson, com.projectt48.globalModel;
    // The structure files (DbStructureStore)
    opens com.projectt48.T10.db to com.google.gson, com.projectt48.globalModel;

    // Found through ServiceLoader (Extensions): without them, no page, no captcha and no REST
    uses com.projectt48.T10.spi.FrontEnd;
    uses com.projectt48.T10.spi.CaptchaComponent;
    uses com.projectt48.T10.spi.RestFront;

    // Found by the container through META-INF/services on the classpath
    provides jakarta.servlet.ServletContainerInitializer
            with com.projectt48.T10.security.T10ServletInitializer;
}
