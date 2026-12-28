package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GroundTimeTest {
    @Test void showsCellsAndTicksOfEachKindOfGround() {
        var time = new GroundTime();
        assertEquals("gaveUp=0/0 trips=\"\" floor={} then={}", time.line());
        for (int i = 0; i < 20; i++) time.spent(GroundTime.Stuff.EARTH, SiteStats.Use.CUT);
        for (int i = 0; i < 7; i++) time.spent(GroundTime.Stuff.EARTH, SiteStats.Use.WALK);
        time.spent(GroundTime.Stuff.EARTH, SiteStats.Use.CLIMB);
        time.spent(GroundTime.Stuff.EARTH, SiteStats.Use.PLACE);
        time.dug(GroundTime.Stuff.EARTH);
        time.spent(GroundTime.Stuff.ROCK, SiteStats.Use.LOOK);
        time.gaveUp(12);
        assertEquals("earth=1/way:8,cut:20,look:0,rest:1 rock=0/way:0,cut:0,look:1,rest:0 gaveUp=1/12 trips=\"\" floor={} then={}", time.line());
    }

    @Test void showsWhatTheOthersFetchTheLongestFirst() {
        var time = new GroundTime();
        time.out("cobblestone", true);
        for (int i = 0; i < 3; i++) time.out("oak_log", i % 2 == 0);
        assertEquals("gaveUp=0/0 trips=\"oak_log:2/3 cobblestone:1/1\" floor={} then={}", time.line());
    }

    @Test void tellsNoMoreThanThirtyTwoItemsApart() {
        var time = new GroundTime();
        for (int i = 0; i < 40; i++) time.out("item" + i, true);
        time.out("item3", false);
        assertEquals(32, time.line().split(":", -1).length - 1);
        assertTrue(time.line().contains("item3:1/2"));
    }

    @Test void showsWhatLetThoseGoWhoSetOut() {
        var time = new GroundTime();
        for (int i = 0; i < 3; i++) time.gone(i == 1 ? "rock" : "enough");
        assertEquals("gaveUp=0/0 trips=\"\" floor={} then={} gone={enough=2, rock=1}", time.line());
    }

    @Test void showsWhyADiggerLeavesItsPlace() {
        var time = new GroundTime();
        for (int i = 0; i < 3; i++) time.stands(i == 1 ? GroundTime.Stand.LAYER : GroundTime.Stand.DIGS);
        assertEquals("gaveUp=0/0 trips=\"\" floor={} then={} stands=\"digs:2 layer:1\"", time.line());
    }

    @Test void showsWhyNobodyDigsOutAFloor() {
        var time = new GroundTime();
        for (int i = 0; i < 3; i++) time.floorGivenUp(i == 1 ? "enough" : "layer");
        time.then("other");
        assertEquals("gaveUp=0/0 trips=\"\" floor={enough=1, layer=2} then={other=1}", time.line());
    }

    @Test void showsWhatEverybodyIsAtWhileGroundIsLeft() {
        var time = new GroundTime();
        for (int i = 0; i < 3; i++) time.hand(i == 1 ? GroundTime.Hand.FIRE : GroundTime.Hand.DIGS);
        assertEquals("gaveUp=0/0 trips=\"\" floor={} then={} hands=\"digs:2 fire:1\"", time.line());
    }
}
