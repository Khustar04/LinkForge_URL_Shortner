package com.linkforge.security;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.linkforge.dto.LoginResponse;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

@Service
public class AccessTokenService {

    private final JwtEncoder encoder;
    private final JwtPolicy policy;
    private final Clock clock;

    public AccessTokenService(JwtEncoder encoder, JwtPolicy policy, Clock clock) {
        this.encoder = encoder;
        this.policy = policy;
        this.clock = clock;
    }

    public LoginResponse issue(long userId) {
        var issued = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var claims = JwtClaimsSet.builder()
                .subject(Long.toString(userId))
                .issuer(policy.issuer())
                .audience(List.of(policy.audience()))
                .issuedAt(issued)
                .expiresAt(issued.plus(policy.lifetime()))
                .build();
        var header = JwsHeader.with(MacAlgorithm.HS256).type(JwtPolicy.TOKEN_TYPE).build();
        var jwt = encoder.encode(JwtEncoderParameters.from(header, claims));
        return new LoginResponse(jwt.getTokenValue(), "Bearer", policy.lifetime().toSeconds());
    }
}
