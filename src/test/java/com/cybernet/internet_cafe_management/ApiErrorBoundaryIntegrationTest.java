package com.cybernet.internet_cafe_management;

import com.cybernet.internet_cafe_management.controller.FileUploadController;
import com.cybernet.internet_cafe_management.controller.ItemController;
import com.cybernet.internet_cafe_management.dto.response.ItemResponse;
import com.cybernet.internet_cafe_management.entity.Item;
import com.cybernet.internet_cafe_management.exception.GlobalExceptionHandler;
import com.cybernet.internet_cafe_management.service.ItemService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.nio.file.Path;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Exercises the MVC error boundary against real controllers with no database or external storage. */
class ApiErrorBoundaryIntegrationTest {
    private final ItemService items = mock(ItemService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp(@TempDir Path uploads) {
        when(items.getItemById(42L)).thenReturn(
                new ItemResponse(42L, "Test menu item", BigDecimal.valueOf(10_000), true, Item.Type.DRINK));

        mvc = MockMvcBuilders.standaloneSetup(new ItemController(items), new FileUploadController(uploads.toString()))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void malformedJsonReturnsBadRequestAndNextReadStillSucceeds() throws Exception {
        rejectThenRead(post("/api/items")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_REQUEST"));
    }

    @Test
    void invalidIdentifierReturnsBadRequestAndNextReadStillSucceeds() throws Exception {
        rejectThenRead(get("/api/items/not-a-number"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_REQUEST"));
    }

    @Test
    void unsupportedMethodReturnsMethodNotAllowedAndNextReadStillSucceeds() throws Exception {
        rejectThenRead(patch("/api/items/42"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.errorCode").value("METHOD_NOT_ALLOWED"))
                .andExpect(header().string("Allow", containsString("GET")));
    }

    @Test
    void unsupportedContentTypeReturnsUnsupportedMediaTypeAndNextReadStillSucceeds() throws Exception {
        rejectThenRead(post("/api/items")
                .contentType(MediaType.TEXT_PLAIN)
                .content("A client sent text to a JSON endpoint"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.errorCode").value("UNSUPPORTED_MEDIA_TYPE"))
                .andExpect(header().string("Accept", containsString(MediaType.APPLICATION_JSON_VALUE)));
    }

    @Test
    void missingFilePartReturnsBadRequestAndNextReadStillSucceeds() throws Exception {
        rejectThenRead(multipart("/api/files/upload"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_REQUEST"));
    }

    private ResultActions rejectThenRead(RequestBuilder request) throws Exception {
        ResultActions rejected = mvc.perform(request);
        mvc.perform(get("/api/items/42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.name").value("Test menu item"));
        verify(items).getItemById(42L);
        verifyNoMoreInteractions(items);
        return rejected;
    }
}
