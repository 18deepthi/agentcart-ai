package com.agentcart.checkout;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

interface OrderRepository extends JpaRepository<Order, Long> {
    Optional<Order> findByIdAndCartId(long id, long cartId);
    Optional<Order> findByProposalId(long proposalId);
}
