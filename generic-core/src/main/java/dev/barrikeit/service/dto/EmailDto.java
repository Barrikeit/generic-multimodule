package dev.barrikeit.service.dto;

import dev.barrikeit.core.data.dto.BaseDto;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder(toBuilder = true)
public class EmailDto extends BaseDto {

  @Email @NotBlank private String email;
}
