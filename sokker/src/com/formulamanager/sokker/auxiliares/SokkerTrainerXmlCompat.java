package com.formulamanager.sokker.auxiliares;

import java.io.IOException;
import java.net.MalformedURLException;

import com.formulamanager.sokker.bo.AsistenteBO;
import com.gargoylesoftware.htmlunit.FailingHttpStatusCodeException;
import com.gargoylesoftware.htmlunit.WebClient;
import com.gargoylesoftware.htmlunit.xml.XmlPage;

/**
 * Adapta exclusivamente la respuesta de /api/trainer al formato XML interno
 * que todavía consume AsistenteBO. No solicita ni utiliza endpoints XML.
 */
public final class SokkerTrainerXmlCompat {
    private SokkerTrainerXmlCompat() {}

    public static XmlPage getXmlPage(WebClient navegador, String url)
            throws FailingHttpStatusCodeException, MalformedURLException, IOException {
        if (!(AsistenteBO.SOKKER_URL + "/xml/trainers.xml").equals(url)) {
            return null;
        }

        Object response = JSONUtil.getJson(navegador, AsistenteBO.SOKKER_URL + "/api/trainer");
        String xml = SokkerTrainerMapping.buildXml(response);
        return SokkerXmlPageFactory.create(navegador, xml, url);
    }
}
