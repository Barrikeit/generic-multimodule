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
import org.hibernate.annotations.BatchSize;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder(toBuilder = true)
@Entity
@Table(name = EntityConstants.LOCATIONS)
@BatchSize(size = EntityConstants.BATCH_SIZE)
public class Location extends GenericCodeEntity<Long, String> {

  @NotNull
  @Size(max = 255)
  @Column(name = EntityConstants.COUNTRY, nullable = false)
  private String country;

  @Size(max = 255)
  @Column(name = EntityConstants.CITY)
  private String city;

  @Override
  public String toString() {
    return "Location{" + "code='" + code + '\'' + '}';
  }
}
