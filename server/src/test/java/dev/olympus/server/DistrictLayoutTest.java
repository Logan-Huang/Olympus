package dev.olympus.server;

import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class DistrictLayoutTest {

    @Test void playerRequestsRequireTheEntirePhrase() {
        assertEquals("detail",TownRequest.parse("Add some detail to the house I’m standing at"));
        assertEquals("detail",TownRequest.parse("Astra, can you decorate this house?"));
        assertEquals("wall",TownRequest.parse("build some town walls"));
        assertEquals("path",TownRequest.parse("connect these two buildings"));
        assertEquals("town",TownRequest.parse("plan a town here"));
        assertEquals("bridge",TownRequest.parse("Build a bridge where I am."));
        assertEquals("stop",TownRequest.parse("Stop town work!"));
        assertNull(TownRequest.parse("Don't build some town walls"));
        assertNull(TownRequest.parse("build a bridge here /stop"));
        assertNull(TownRequest.parse("I wish I could build a bridge here"));
    }


    @Test void districtVoteIsBoundedAndCannotExecuteAsAnOrdinaryAction() throws IOException {
        String vote = """
                {"type":"proposal","proposal":{"requestId":"00000000-0000-4000-8000-000000000001",
                "worldId":"00000000-0000-4000-8000-000000000002","agentId":"00000000-0000-4000-8000-000000000003",
                "source":"chatgpt","action":{"type":"design","style":"briar","wood":"oak",
                "width":7,"depth":7,"turns":-1,"district":[1,0]}}}
                """;
        var value = assertInstanceOf(Protocol.Proposal.class,Protocol.decode(vote));
        assertEquals(List.of(1,0),assertInstanceOf(Protocol.DistrictVote.class,value.action()).groups());
        assertFalse(Protocol.allowed(value.action(),false,false));
        for (String invalid : List.of("[]","[1,1]","[-1]","[32]","[1.0]","[true]","[0,1,2,3,4,5,6,7,8,9,10,11,12]",
                "[0],\"plot\":0","[0],\"x\":4","[\"/op\"]"))
            assertThrows(IOException.class,() -> Protocol.decode(vote.replace("[1,0]",invalid)));
    }
}
