package dev.barrikeit.service.dto;

import dev.barrikeit.core.data.dto.BaseDto;
import dev.barrikeit.core.validation.Password;
import jakarta.validation.constraints.NotBlank;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder(toBuilder = true)
public class ChangePasswordDto extends BaseDto {

  /** Only compared with the stored one, so whatever registration accepted must get through. */
  @NotBlank private String currentPassword;

  @Password @NotBlank private String newPassword;
}
