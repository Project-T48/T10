module com.projectt48.T10 {
    requires transitive com.projectt48.vaadinUi;
    requires transitive com.google.gson;
    requires com.google.zxing;
    requires com.google.zxing.javase;
    requires flow.data;
    requires flow.html.components;
    requires transitive flow.server;
    // static : nécessaire à la compilation (T10StartupListener observe StartupEvent), facultatif au
    // lancement — une application sans Quarkus ne charge jamais cet observateur CDI.
    requires static io.quarkus.core;
    requires transitive jakarta.annotation;
    requires transitive jakarta.cdi;
    requires transitive jakarta.servlet;
    requires transitive java.logging;
    requires transitive java.sql;
    requires transitive org.apache.commons.codec;
    requires transitive org.jspecify;
    requires logFacility;
    requires otp.java;
    requires vaadin.button.flow;
    requires vaadin.checkbox.flow;
    requires vaadin.icons.flow;
    requires vaadin.notification.flow;
    requires vaadin.progress.bar.flow;
    requires vaadin.ordered.layout.flow;
    requires vaadin.text.field.flow;
    requires com.h2database;
    requires vaadin.select.flow;
    requires java.datatransfer;
    requires transitive com.projectt48.globalEncryptCore;
    requires com.projectt48.globalEncryptVector;
    requires com.zaxxer.hikari;
    requires static org.jetbrains.annotations;
    requires com.webauthn4j.core;
    requires java.net.http;
    requires org.postgresql.jdbc;
    requires flyway.core;
    requires vaadin.slider.flow;
    requires vaadin.confirm.dialog.flow;
    requires vaadin.upload.flow;
    requires vaadin.markdown.flow;
    requires vaadin.charts.flow;
    requires jakarta.validation;

    exports com.projectt48.T10.api;
    exports com.projectt48.T10.models;
    exports com.projectt48.T10.records;
    exports com.projectt48.T10.interfaces;
    exports com.projectt48.T10.enums;
    exports com.projectt48.T10.realm;
    exports com.projectt48.T10.functions to com.google.gson;

    opens com.projectt48.T10.records to com.google.gson;

    // Découvert par le conteneur via META-INF/services sur le classpath ; cette clause est ce qui
    // rend la même découverte possible quand T10 tourne sur le module path.
    provides jakarta.servlet.ServletContainerInitializer
            with com.projectt48.T10.security.T10ServletInitializer;
}
