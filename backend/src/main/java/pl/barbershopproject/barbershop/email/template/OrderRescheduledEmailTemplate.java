package pl.barbershopproject.barbershop.email.template;

import org.springframework.web.util.HtmlUtils;

public final class OrderRescheduledEmailTemplate {

    private static final String SUBJECT = "Zmiana terminu wizyty";

    private OrderRescheduledEmailTemplate() {
    }

    public static String subject() {
        return SUBJECT;
    }

    public static String plainText(String service, String previous, String start) {
        return """
                Cześć!

                Termin Twojej wizyty w salonie YourBarbershop został zmieniony.

                Usługa: %s
                Poprzedni termin: %s
                Nowy termin: %s
                Godziny podano w czasie lokalnym salonu (Europe/Warsaw).

                Do zobaczenia w salonie! Prosimy o przybycie kilka minut wcześniej.

                Z poważaniem,
                Zespół YourBarbershop
                """.formatted(value(service), value(previous), value(start));
    }

    public static String html(String service, String previous, String start) {
        return """
                <!doctype html>
                <html lang="pl">
                  <head>
                    <meta charset="UTF-8" />
                    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                    <title>Zmiana terminu wizyty</title>
                    <style>
                      @media (max-width: 420px) {
                        .visit-content { padding:24px 16px !important; }
                      }
                    </style>
                  </head>
                  <body style="margin:0; padding:0; background-color:#f4f4f5; font-family:Arial, Helvetica, sans-serif; color:#18181b;">
                    <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="background-color:#f4f4f5; padding:32px 16px;">
                      <tr>
                        <td align="center">
                          <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="max-width:560px; background-color:#ffffff; border-radius:16px; overflow:hidden; border:1px solid #e4e4e7;">
                            <tr>
                              <td style="background-color:#18181b; padding:30px 24px; text-align:center;">
                                <h1 style="margin:0; color:#ffffff; font-size:28px; letter-spacing:0.4px;">
                                  YourBarbershop
                                </h1>
                                <p style="margin:8px 0 0; color:#d4d4d8; font-size:14px;">
                                  Zmiana terminu wizyty
                                </p>
                              </td>
                            </tr>

                            <tr>
                              <td class="visit-content" style="padding:34px 32px;">
                                <h2 style="margin:0 0 14px; color:#18181b; font-size:24px;">
                                  Cześć 👋
                                </h2>
                                <p style="margin:0 0 22px; color:#52525b; font-size:15px; line-height:1.6;">
                                  Termin Twojej wizyty w salonie YourBarbershop został zmieniony.
                                </p>

                                <table width="100%%" cellspacing="0" cellpadding="0" style="table-layout:fixed; border-collapse:separate; border-spacing:0; border:1px solid #e4e4e7; border-radius:12px; overflow:hidden; margin:24px 0 12px; overflow-wrap:anywhere;">
                                  <tr>
                                    <th scope="row" width="38%%" style="padding:14px 12px; background-color:#fafafa; text-align:left; color:#52525b; font-size:13px; font-weight:400;">
                                      Usługa
                                    </th>
                                    <td style="padding:14px 12px; color:#18181b; font-size:14px; font-weight:600;">
                                      %s
                                    </td>
                                  </tr>
                                  <tr>
                                    <th scope="row" style="padding:14px 12px; background-color:#fafafa; text-align:left; color:#52525b; font-size:13px; font-weight:400; border-top:1px solid #e4e4e7;">
                                      Poprzedni termin
                                    </th>
                                    <td style="padding:14px 12px; color:#71717a; font-size:14px; border-top:1px solid #e4e4e7;">
                                      %s
                                    </td>
                                  </tr>
                                  <tr>
                                    <th scope="row" style="padding:14px 12px; background-color:#f4f4f5; text-align:left; color:#18181b; font-size:13px; border-top:1px solid #e4e4e7;">
                                      Nowy termin
                                    </th>
                                    <td style="padding:14px 12px; background-color:#f4f4f5; color:#18181b; font-size:15px; border-top:1px solid #e4e4e7;">
                                      <strong>%s</strong>
                                    </td>
                                  </tr>
                                </table>
                                <p style="margin:0; color:#71717a; font-size:13px; line-height:1.6;">
                                  Godziny podano w czasie lokalnym salonu (Europe/Warsaw).
                                </p>

                                <div style="background-color:#fafafa; border:1px solid #e4e4e7; border-radius:12px; padding:18px 20px; margin:26px 0;">
                                  <p style="margin:0; color:#3f3f46; font-size:14px; line-height:1.6;">
                                    Do zobaczenia w salonie! Prosimy o przybycie kilka minut wcześniej.
                                  </p>
                                </div>

                                <p style="margin:0; color:#71717a; font-size:13px; line-height:1.6;">
                                  Z poważaniem,<br />
                                  Zespół YourBarbershop
                                </p>
                              </td>
                            </tr>

                            <tr>
                              <td style="padding:20px 32px; background-color:#fafafa; border-top:1px solid #e4e4e7; text-align:center;">
                                <p style="margin:0; color:#71717a; font-size:12px;">
                                  © YourBarbershop. To jest wiadomość automatyczna.
                                </p>
                              </td>
                            </tr>
                          </table>
                        </td>
                      </tr>
                    </table>
                  </body>
                </html>
                """.formatted(
                HtmlUtils.htmlEscape(value(service)),
                HtmlUtils.htmlEscape(value(previous)),
                HtmlUtils.htmlEscape(value(start))
        );
    }

    private static String value(String text) {
        return text == null || text.isBlank() ? "-" : text;
    }
}
