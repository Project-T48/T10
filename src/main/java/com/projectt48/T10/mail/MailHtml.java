package com.projectt48.T10.mail;

import jakarta.annotation.Nullable;

/** The little HTML T10 writes for its messages: nested tables and inline styles, what mail readers show. */
final class MailHtml {

    private MailHtml() {
        // utility class
    }

    static String escape(@Nullable String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    /** Plain text as paragraphs: a blank line starts another, a line break stays one. */
    static String paragraphs(String text) {
        StringBuilder out = new StringBuilder();
        for (String paragraph : text.strip().split("\\R{2,}")) {
            if (!paragraph.isBlank()) {
                out.append("<p style=\"margin:0 0 16px 0;font-size:15px;line-height:1.55\">")
                        .append(escape(paragraph.strip()).replaceAll("\\R", "<br>")).append("</p>\n");
            }
        }
        return out.toString();
    }

    static String code(String code) {
        return "<p style=\"margin:0 0 16px 0;padding:14px 0;text-align:center;font-size:28px;font-weight:bold;"
                + "letter-spacing:4px;font-family:Consolas,Menlo,monospace;border:1px solid #c9ced6;border-radius:6px\">"
                + escape(code) + "</p>\n";
    }

    static String link(String address, String label) {
        return "<p style=\"margin:0 0 16px 0;font-size:15px;line-height:1.55\"><a href=\"" + escape(address) + "\">"
                + escape(label) + "</a></p>\n";
    }

    static String small(String text) {
        return "<p style=\"margin:16px 0 0 0;font-size:13px;line-height:1.5;color:#5b6470\">" + escape(text) + "</p>\n";
    }

    /** T10's own presentation: sober, readable without images. */
    static String page(String title, String language, String content) {
        return "<!DOCTYPE html>\n<html lang=\"" + escape(language) + "\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>" + escape(title)
                + "</title></head>\n<body style=\"margin:0;padding:0;background:#f3f5f8;color:#1c2430;"
                + "font-family:Segoe UI,Helvetica,Arial,sans-serif\">\n"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\"><tr><td align=\"center\" "
                + "style=\"padding:24px 12px\">\n<table role=\"presentation\" width=\"560\" cellpadding=\"0\" "
                + "cellspacing=\"0\" style=\"max-width:560px;width:100%;background:#ffffff;border:1px solid #dfe3e8;"
                + "border-radius:8px\"><tr><td style=\"padding:28px 28px 24px 28px\">\n" + content
                + "</td></tr></table>\n</td></tr></table>\n</body></html>\n";
    }

    /** The words of an HTML message, for the readers that show text alone. */
    static String toText(String html) {
        String text = html.replaceAll("(?is)<(head|style|script|title)\\b.*?</\\1\\s*>", " ")
                .replaceAll("(?s)<!--.*?-->", " ")
                .replaceAll("[\\r\\n\\t]+", " ")
                .replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</(p|div|h[1-6]|tr|li|table)\\s*>", "\n\n")
                .replaceAll("(?s)<[^>]*>", "")
                .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&amp;", "&");
        return text.replaceAll("[ \\u00A0]+", " ").replaceAll(" ?\\n ?", "\n").replaceAll("\\n{3,}", "\n\n").strip();
    }
}
