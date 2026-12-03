package com.ecom.product_service.dto;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

import com.ecom.product_service.model.Product;

@Mapper(componentModel = "spring")
public interface ProductMapper {

    Product toEntity(ProductRequest productRequest);

    ProductResponse toResponse(Product product);

    @Mapping(target = "productId", ignore = true)
    void updateEntityFromRequest(ProductRequest request, @MappingTarget Product product);
}
