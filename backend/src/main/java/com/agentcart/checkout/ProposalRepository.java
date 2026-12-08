package com.agentcart.checkout;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

interface ProposalRepository extends JpaRepository<CheckoutProposal, Long> {
    Optional<CheckoutProposal> findByIdAndCartId(long id, long cartId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from CheckoutProposal p where p.id = :id and p.cartId = :cartId")
    Optional<CheckoutProposal> lockOwned(@Param("id") long id, @Param("cartId") long cartId);
}
