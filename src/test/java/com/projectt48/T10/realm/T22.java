package com.projectt48.T10.realm;

import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.interfaces.MailSupport;
import com.projectt48.T10.records.MailRequest;
import com.projectt48.T10.records.MailVersion;

import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/** A realm with its own versions of the messages: each test says which. */
public class T22 implements FullRealmDefinition, MailSupport {

    public static volatile Function<MailRequest, MailVersion> version = request -> null;
    public static volatile String page;

    @Override
    public List<Locale> getAvailableLocales() {
        return List.of(Locale.FRENCH, Locale.ENGLISH);
    }

    @Override
    public String codePage() {
        return page;
    }

    @Override
    public MailVersion mail(MailRequest request) {
        return version.apply(request);
    }
}
