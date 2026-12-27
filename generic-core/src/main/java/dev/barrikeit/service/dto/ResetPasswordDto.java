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
public class ResetPasswordDto extends BaseDto {

  /** Without validations: any code that does not work, also none, gives the same 404. */
  private String code;

  @Password @NotBlank private String newPassword;
}
