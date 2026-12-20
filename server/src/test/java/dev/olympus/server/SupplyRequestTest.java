package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class SupplyRequestTest {
    @Test void chestAndPersonalQuantitiesAreDifferent() {
        var store=SupplyRequest.parse("put all the cobblestone in the double chest near me");
        assertEquals(new SupplyRequest(SupplyRequest.Kind.STORE,"cobblestone",Integer.MAX_VALUE,true,false), store);
        var give=new SupplyRequest(SupplyRequest.Kind.GIVE,"cobblestone",64,false,true);
        assertEquals(give,SupplyRequest.parse("give me 64 cobblestone"));
        assertEquals(give,SupplyRequest.parse("could someone please bring me a stack of cobble?"));
        assertEquals(give,SupplyRequest.parse("give 64 cobblestone to me please"));
        assertEquals("Orion", PlayerChat.parse("Orion, give me 64 cobble").alias());
        assertEquals("oak_planks", SupplyRequest.parse("please stash all your oak planks in this chest").item());
        assertEquals(128,SupplyRequest.parse("put 2 stacks of stone into the chest here").count());
    }
    @Test void oneTieredTool() {
        for(String tier:java.util.List.of("wooden","stone","copper","iron","diamond")) {
            var tool=SupplyRequest.parse("craft a "+tier+" pickaxe");
            assertEquals(tier+"_pickaxe",tool.item());
            assertEquals(tool,SupplyRequest.parse("get a "+tier+" pick"));
            assertFalse(tool.handOver());
            assertTrue(SupplyRequest.parse("make me a "+tier+" axe").handOver());
        }
        assertEquals("wooden_pickaxe",SupplyRequest.parse("could you craft a wood pick axe").item());
        assertTrue(FieldTools.tier("diamond_pickaxe")>FieldTools.tier("iron_pickaxe"));
        assertTrue(FieldTools.tier("stone_axe")>FieldTools.tier("wooden_axe"));
        assertEquals(0,FieldTools.tier("oak_planks"));
    }
    @Test void rejectsUntrustedOrAmbiguousInstructions() {
        for(String s:java.util.List.of("give me 0 cobblestone","give me 9999 stone","craft 5 wooden axes",
                "make a pickaxe","/give me 64 stone","give me 3 diamond; stop","craft a stone axe\nstop",
                "put all cobblestone into the chest and take it out","give me a command block",
                "how much cobblestone do we have","who has diamonds","get 5 gunpowder"))
            assertNull(SupplyRequest.parse(s),s);
    }
}
