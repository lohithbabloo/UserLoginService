package learning.project.userloginservice.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;

import learning.project.userloginservice.model.OAuthProvider;

public interface OAuthProviderRepository extends JpaRepository<OAuthProvider,String>{
    @Query("select p from OAuthProvider p where p.providerId = ?1 and p.oAuthProvider = ?2")
    OAuthProvider identity(String providerId, String provider);

    @Query("SELECT p FROM OAuthProvider p WHERE p.providerId = ?1 AND p.oAuthProvider = ?2 AND p.tokenStatus = ?3")
    OAuthProvider findByProviderIdAndOAuthProviderAndTokenStatus(String id,String providerName,String tokenStatus);

    @Modifying
    @Query("update OAuthProvider p set p.encryptedAccessToken = null where p.id = ?1 and p.encryptedAccessToken = ?2")
    int clearCredential(String providerId, String expectedCiphertext);

    @Query("select p from OAuthProvider p WHERE p.oAuthUser.id = ?1 AND p.oAuthProvider = ?2 AND p.tokenStatus = ?3")
    OAuthProvider findActiveProvider(String id,String providerName,String tokenStatus);
}
