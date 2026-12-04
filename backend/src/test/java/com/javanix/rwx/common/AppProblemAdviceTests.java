package com.javanix.rwx.common;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The problems that only RWX has, over a real MockMvc dispatch. A test-only controller (nested, hence not
 * component-scanned) throws the exceptions. The generic problems are tested in the shared libraries and, over the
 * whole application, by the API tests of each module (a value outside a contract enum is 400 {@code validation} in
 * {@code DataSourcesApiTests}).
 */
class AppProblemAdviceTests {

    static final UUID EXISTING = UUID.fromString("00000000-0000-0000-0000-00000000abcd");

    @RestController
    static class Throwing {

        @GetMapping("/gone")
        String gone() {
            throw new GoneException();
        }

        @GetMapping("/duplicate")
        String duplicate() {
            throw new DuplicateException(EXISTING);
        }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Throwing()).setControllerAdvice(new AppProblemAdvice())
            .build();

    @Test
    void goneIs410WithTheGoneCode() throws Exception {
        mvc.perform(get("/gone")).andExpect(status().isGone()).andExpect(jsonPath("$.code").value("gone"));
    }

    @Test
    void aDuplicateIs409WithTheExistingId() throws Exception {
        mvc.perform(get("/duplicate")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("duplicate"))
                .andExpect(jsonPath("$.existingId").value(EXISTING.toString()));
    }
}
