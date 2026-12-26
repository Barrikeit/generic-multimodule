package dev.barrikeit.model.domain;

import dev.barrikeit.core.springframework.data.entity.GenericCodeEntity;
import dev.barrikeit.util.constants.EntityConstants;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

@SuperBuilder(toBuilder = true)
@AllArgsConstructor
@NoArgsConstructor
@Getter
@Setter
@Entity
@Table(name = EntityConstants.MODULES)
public class Module extends GenericCodeEntity<Long, String> {

  @Size(max = 200)
  @NotNull
  @Column(name = EntityConstants.NAME, nullable = false, length = 200)
  private String name;

  @Override
  public String toString() {
    return "Module{" + "code='" + code + '\'' + '}';
  }
}
