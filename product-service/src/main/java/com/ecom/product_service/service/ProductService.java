package com.ecom.product_service.service;

import java.util.List;
import java.util.NoSuchElementException;

import org.springframework.stereotype.Service;

import com.ecom.product_service.dto.ProductMapper;
import com.ecom.product_service.dto.ProductRequest;
import com.ecom.product_service.dto.ProductResponse;
import com.ecom.product_service.exception.ResourceNotFoundException;
import com.ecom.product_service.model.Product;
import com.ecom.product_service.repository.ProductRepository;

import jakarta.transaction.Transactional;

@Service
public class ProductService {

	private final ProductRepository productRepository;
	private final ProductMapper productMapper;

	public ProductService(ProductRepository productRepository, ProductMapper productMapper) {
		this.productRepository = productRepository;
		this.productMapper = productMapper;
	}

	public List<ProductResponse> getAllProducts() {
		return productRepository.findAll()
				.stream()
				.map(productMapper::toResponse)
				.toList();
	}

	public ProductResponse getProductById(Long id) {
		Product product = productRepository.findById(id)
				.orElseThrow(() -> new NoSuchElementException("Product not found with id: " + id));
		return productMapper.toResponse(product);
	}

	public ProductResponse createProduct(ProductRequest request) {
		Product product = productMapper.toEntity(request);
		Product savedProduct = productRepository.save(product);
		return productMapper.toResponse(savedProduct);

	}

	public ProductResponse updateProduct(Long id, ProductRequest request) {
		Product existingProduct = productRepository.findById(id)
				.orElseThrow(() -> new ResourceNotFoundException("Product not found with id: " + id));
		productMapper.updateEntityFromRequest(request, existingProduct);

		Product updatedProduct = productRepository.save(existingProduct);
		return productMapper.toResponse(updatedProduct);

	}

	public void delete(Long id) {
		if (!productRepository.existsById(id)) {
			throw new NoSuchElementException("Product not found with id: " + id);
		}
		productRepository.deleteById(id);
	}
}
