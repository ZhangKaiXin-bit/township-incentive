package app.bonus;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:bonus_flow;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class BonusFlowTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    final String base="/api/bonus/",h="X-Bonus",p="2031-05";
    String login(String name)throws Exception{
        var r=mvc.perform(post(base+"login").contentType("application/json").content("{\"login\":\""+name+"\",\"password\":\"Demo@2026\"}")).andExpect(status().isOk()).andReturn();
        return json.readTree(r.getResponse().getContentAsByteArray()).get("token").asText();
    }
    MockMultipartFile sample(String token,String type)throws Exception{
        var bytes=mvc.perform(get(base+"excel/"+type).param("period",p).header(h,token)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertTrue(bytes.length>500);return new MockMultipartFile("file","sample.xlsx","application/octet-stream",bytes);
    }
    @Test void branchCityAndAdmin()throws Exception{
        String north=login("north"),south=login("south"),hill=login("hill"),city=login("city"),admin=login("admin");
        mvc.perform(get(base+"data/logs").header(h,city)).andExpect(status().isForbidden());
        mvc.perform(post(base+"goal").header(h,north).contentType("application/json").content("{\"code\":\"A02\",\"amount\":100}")).andExpect(status().isForbidden());
        mvc.perform(post(base+"goal").header(h,north).contentType("application/json").content("{\"amount\":0}")).andExpect(status().isBadRequest());
        var facts=sample(city,"facts");
        mvc.perform(multipart(base+"import/facts").file(facts).param("period",p).header(h,north)).andExpect(status().isForbidden());
        mvc.perform(multipart(base+"import/facts").file(facts).param("period",p).header(h,city)).andExpect(status().isBadRequest());
        for(String t:new String[]{north,south,hill})mvc.perform(multipart(base+"import/goals").file(sample(t,"goals")).param("period",p).header(h,t)).andExpect(status().isOk());
        mvc.perform(multipart(base+"import/facts").file(facts).param("period",p).param("preview","true").header(h,city)).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(3));
        mvc.perform(get(base+"data/results").param("period",p).header(h,city)).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(multipart(base+"import/facts").file(facts).param("period",p).header(h,city)).andExpect(status().isOk());
        mvc.perform(multipart(base+"import/facts").file(facts).param("period",p).header(h,city)).andExpect(status().isBadRequest());
        mvc.perform(get(base+"data/results").param("period",p).header(h,north)).andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].payout").value(3900.0));
        String rule="""
            {"since_month":"2031-05","until_month":"2031-06","base_amt":3000,"low_pct":90,"high_pct":100,"low_mult":0.1,"mid_mult":1,"high_mult":2,"min_amt":1000,"max_amt":4000,"veto_on":1}
            """;
        mvc.perform(post(base+"rule").header(h,city).contentType("application/json").content(rule)).andExpect(status().isForbidden());
        mvc.perform(post(base+"rule").header(h,admin).contentType("application/json").content(rule)).andExpect(status().isOk());
        mvc.perform(post(base+"recalculate").param("period",p).header(h,admin)).andExpect(status().isOk());
        mvc.perform(get(base+"data/results").param("period",p).header(h,city)).andExpect(jsonPath("$[0].payout").value(4000.0)).andExpect(jsonPath("$[1].payout").value(1000.0)).andExpect(jsonPath("$[2].payout").value(0.0));
        sample(city,"results");
    }
}
