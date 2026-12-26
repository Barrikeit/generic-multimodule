package dev.barrikeit.service.dto;

import dev.barrikeit.core.data.dto.BaseDto;
import jakarta.validation.constraints.Size;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder(toBuilder = true)
public class BanDto extends BaseDto {

  @Size(max = 255)
  private String reason;
}
