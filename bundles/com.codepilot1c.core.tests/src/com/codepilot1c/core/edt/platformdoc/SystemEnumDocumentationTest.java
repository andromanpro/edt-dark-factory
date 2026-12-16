// SPDX-License-Identifier: AGPL-3.0-only
package com.codepilot1c.core.edt.platformdoc;

import static org.junit.Assert.*;
import java.util.List;
import org.junit.Test;
import com._1c.g5.v8.dt.mcore.McoreFactory;
import com._1c.g5.v8.dt.mcore.Property;
import com._1c.g5.v8.dt.mcore.Type;

public class SystemEnumDocumentationTest {
    private static Type type(String name) {
        Type t = McoreFactory.eINSTANCE.createType();
        t.setName(name);
        t.setSysEnum(true);
        t.setContextDef(McoreFactory.eINSTANCE.createContextDef());
        return t;
    }

    private static Property value(Type owner, Type target, String name) {
        Property p = McoreFactory.eINSTANCE.createProperty();
        p.setName(name);
        p.setReadable(true);
        p.setWritable(false);
        var ref = McoreFactory.eINSTANCE.createTypeContainerRef();
        ref.getTypes().add(target);
        p.setTypeContainer(ref);
        owner.getContextDef().getProperties().add(p);
        return p;
    }

    @Test public void showsTypedConstantsOnThePublicScalar() {
        var scalar = type("RoundMode");
        var owner = type("EnumRoundMode");
        var down = value(owner, scalar, "Round15as10");
        var up = value(owner, scalar, "Round15as20");
        value(owner, type("Other"), "WrongType");
        value(owner, scalar, "Variable").setWritable(true);
        assertEquals(List.of(down, up), EdtPlatformDocumentationService.documentedProperties(
                scalar, name -> {
                    assertEquals("RoundMode", name);
                    return List.of(value(type("Globals"), owner, name));
                }));
    }

    @Test public void leavesOrdinaryTypesAndExistingPropertiesAlone() {
        var scalar = type("Item");
        var owner = type("EnumItem");
        value(owner, scalar, "Extra");
        scalar.setSysEnum(false);
        assertTrue(EdtPlatformDocumentationService.documentedProperties(scalar, name -> { throw new AssertionError(name); }).isEmpty());
        scalar.setSysEnum(true);
        var original = value(scalar, scalar, "Existing");
        assertEquals(List.of(original), EdtPlatformDocumentationService.documentedProperties(scalar, name -> { throw new AssertionError(name); }));
    }

    @Test public void doesNotInferValuesFromSimilarNamesOrOtherEnumerations() {
        var scalar = type("RoundMode");
        var other = type("EnumRoundModeExtra");
        value(other, scalar, "LooksLikeAConstant");
        var owner = type("EnumRoundMode");
        value(owner, type("Other"), "Another");
        assertTrue(EdtPlatformDocumentationService.documentedProperties(scalar, name -> List.of(
                value(type("Globals"), other, "RoundModeExtra"),
                value(type("Globals"), owner, "RoundMode"))).isEmpty());
    }
}
