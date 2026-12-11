package com.kaoyan.ai.infrastructure.ai;

import static com.kaoyan.ai.common.Jsons.obj;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.api.contract.ContractRegistry;
import com.kaoyan.ai.common.ApiException;
import org.junit.jupiter.api.Test;

class AvatarModelResultTests {
  @Test
  void validatesAvatarRepliesWithMissingOrExplicitlyNullAudioFields() throws Exception {
    ContractRegistry contract = new ContractRegistry();
    ModelGateway gateway = new ModelGateway("", "", "test-model", "", "", 1, contract);
    ObjectNode reply = obj("text", "你好！", "actionCode", "speak");
    for (boolean explicitNull : new boolean[] {false, true}) {
      if (explicitNull) {
        reply.putNull("transcript");
        reply.putNull("audioFileId");
      }
      JsonNode result = gateway.normalize("AvatarInteraction", reply);
      contract.model("AvatarInteraction", result);
      assertTrue(result.path("transcript").isNull());
      assertTrue(result.path("audioFileId").isNull());
    }
    reply.put("transcript", "语音转写");
    assertEquals("语音转写", gateway.normalize("AvatarInteraction", reply).path("transcript").asText());
    reply.remove("text");
    assertThrows(ApiException.class, () -> gateway.normalize("AvatarInteraction", reply));
  }
}
