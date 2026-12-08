package com.agentcart.catalog;

import com.agentcart.config.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CatalogServiceTest {
    @Mock
    ProductRepository products;

    @Test
    void comparisonRejectsDuplicateIdsBeforeQuery() {
        CatalogService catalog = new CatalogService(products, "USD");
        assertThatThrownBy(() -> catalog.compare(List.of(1L, 1L))).isInstanceOf(ApiException.class);
        verifyNoInteractions(products);
    }

    @Test
    @SuppressWarnings("unchecked")
    void recommendationsUseStableOrderingAndRequestedLimit() {
        when(products.findAll(isA(Specification.class), any(Pageable.class))).thenReturn(Page.empty());
        CatalogService catalog = new CatalogService(products, "USD");
        assertThat(catalog.recommend("speaker", "Audio", null, 3)).isEmpty();

        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(products).findAll(isA(Specification.class), page.capture());
        assertThat(page.getValue().getPageSize()).isEqualTo(3);
        assertThat(page.getValue().getSort()).containsExactly(Sort.Order.asc("unitPrice"),
                Sort.Order.desc("stockQuantity"), Sort.Order.asc("id"));
    }
}
