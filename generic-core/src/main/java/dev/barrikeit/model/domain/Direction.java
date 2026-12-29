package dev.barrikeit.model.domain;

import dev.barrikeit.core.springframework.data.entity.GenericEntity;
import dev.barrikeit.util.constants.EntityConstants;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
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
@Table(name = EntityConstants.DIRECTIONS)
@BatchSize(size = EntityConstants.BATCH_SIZE)
public class Direction extends GenericEntity<UUID> {

  @NotNull
  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = EntityConstants.ID_LOCATION, nullable = false)
  private Location location;

  @NotNull
  @Size(max = 255)
  @Column(name = EntityConstants.STREET, nullable = false)
  private String street;

  @NotNull
  @Size(max = 20)
  @Column(name = EntityConstants.NUMBER, nullable = false, length = 20)
  private String number;

  @Size(max = 20)
  @Column(name = EntityConstants.POSTAL_CODE, length = 20)
  private String postalCode;

  @Size(max = 255)
  @Column(name = EntityConstants.EXTRA)
  private String extra;

  @Override
  public String toString() {
    return "Direction{" + "id=" + id + '}';
  }
}
