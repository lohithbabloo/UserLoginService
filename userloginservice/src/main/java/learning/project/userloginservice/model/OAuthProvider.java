package learning.project.userloginservice.model;

import java.time.LocalDateTime;


import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "OAUTH_PROVIDER")
@Getter
@Setter
public class OAuthProvider {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @Column(name = "OAUTH_PROVIDER")
    private String oAuthProvider;

    @Column(name = "CREATE_DATE")
    private LocalDateTime createDateTime = LocalDateTime.now();

    @Column(name = "PROVIDER_ID")
    private String providerId;

    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "ENCRYPTED_ACCESS_TOKEN", columnDefinition = "text")
    private String encryptedAccessToken;

    @Column(name = "TOKEN_STATUS")
    private String tokenStatus;

    @ManyToOne
    @JoinColumn(name = "OAUTH_USER_ID")
    private OAuthUser oAuthUser;
}
