package com.ecom.inventory_service.client.dto;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import com.ecom.inventory_service.model.Inventory;

@Mapper(componentModel = "spring")
public interface InventoryMapper {

    @Mapping(target = "version", ignore = true)
    @Mapping(target = "id", ignore = true)
    Inventory toEntity(InventoryRequest request);

    @Mapping(target = "availableQuantity", expression = "java(inventory.getStockQuantity() - inventory.getReservedQuantity())")
    InventoryResponse toResponse(Inventory inventory);

    // Never overwrite id or version during updates so @Version optimistic locking
    // works properly
    // @Version tag in Inventory entity is for locking where hibernate manages it
    // self
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "version", ignore = true)
    void updateEntityFromRequest(InventoryRequest request, @MappingTarget Inventory inventory);
}
