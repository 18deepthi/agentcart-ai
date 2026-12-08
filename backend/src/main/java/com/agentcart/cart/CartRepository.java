package com.agentcart.cart;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

interface CartRepository extends JpaRepository<Cart, Long> {
    Optional<Cart> findByOwnerToken(String ownerToken);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Cart c where c.ownerToken = :owner")
    Optional<Cart> lockByOwner(@Param("owner") String owner);
}
