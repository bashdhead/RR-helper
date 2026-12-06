package com.rr.helper;

import androidx.core.graphics.PathParser;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.*;

/** Android's float-based path parser cannot read compact SVG arc flags such as "00". */
public class DistroLogoTest {
    @Test public void distroLogosHaveCompleteAndroidPathParameters() throws Exception {
        for (String icon : new String[]{"ic_linux", "ic_ubuntu", "ic_debian", "ic_kali", "ic_alpine", "ic_shutdown"}) {
            File file = new File("src/main/res/drawable/" + icon + ".xml");
            NodeList paths = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("path");
            assertTrue(icon, paths.getLength() > 0);
            for (int i = 0; i < paths.getLength(); i++) {
                String data = ((Element) paths.item(i)).getAttribute("android:pathData");
                PathParser.PathDataNode[] commands = PathParser.createNodesFromPathData(data);
                assertNotNull(icon, commands);
                for (PathParser.PathDataNode command : commands) {
                    char type = command.getType();
                    float[] params = command.getParams();
                    int arity;
                    switch (Character.toUpperCase(type)) {
                        case 'A': arity = 7; break;
                        case 'C': arity = 6; break;
                        case 'S': case 'Q': arity = 4; break;
                        case 'M': case 'L': case 'T': arity = 2; break;
                        case 'H': case 'V': arity = 1; break;
                        case 'Z': assertEquals(icon, 0, params.length); continue;
                        default: fail("Unknown path command in " + icon); continue;
                    }
                    assertEquals(icon + " " + type, 0, params.length % arity);
                    if (Character.toUpperCase(type) == 'A') {
                        for (int k = 0; k < params.length; k += 7) {
                            assertTrue(icon, params[k + 3] == 0 || params[k + 3] == 1);
                            assertTrue(icon, params[k + 4] == 0 || params[k + 4] == 1);
                        }
                    }
                }
            }
        }
    }
}
