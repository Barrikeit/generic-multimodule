package dev.barrikeit.service.mapper;

import dev.barrikeit.model.domain.UserSecurity;
import dev.barrikeit.service.dto.UserSecurityDto;
import dev.barrikeit.core.data.mapper.BaseMapper;
import dev.barrikeit.core.util.TimeUtil;
import java.time.OffsetDateTime;
import org.mapstruct.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

@Mapper(
    componentModel = "spring",
    injectionStrategy = InjectionStrategy.CONSTRUCTOR,
    unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface UserSecurityMapper extends BaseMapper<UserSecurity, UserSecurityDto> {

  @Mapping(target = "owner", ignore = true)
  UserSecurity toEntity(UserSecurityDto source);

  @Mapping(target = "lockedUntil", expression = "java(lockForAdministrators(source))")
  UserSecurityDto toDto(UserSecurity source);

  /** The end of the lock, if there is one now and an administrator asks: nobody else must know. */
  @Named("lockForAdministrators")
  default OffsetDateTime lockForAdministrators(UserSecurity security) {
    Authentication requester = SecurityContextHolder.getContext().getAuthentication();
    boolean administrator =
        requester != null
            && requester.getAuthorities().stream().anyMatch(a -> "ADM".equals(a.getAuthority()));
    return administrator && security.isLockedAt(TimeUtil.offsetDateTimeNow())
        ? security.getLockedUntil()
        : null;
  }

  @Mapping(target = "id", ignore = true)
  @Mapping(target = "owner", ignore = true)
  void updateEntity(UserSecurityDto source, @MappingTarget UserSecurity target);
}
