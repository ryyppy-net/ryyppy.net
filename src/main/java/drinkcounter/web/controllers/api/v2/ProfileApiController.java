/*
 * To change this template, choose Tools | Templates
 * and open the template in the editor.
 */
package drinkcounter.web.controllers.api.v2;

import drinkcounter.DrinkLog;
import drinkcounter.Promilles;
import drinkcounter.UserAccounts;
import drinkcounter.alcoholcalculator.AlcoholCalculator;
import drinkcounter.authentication.LoggedInUser;
import drinkcounter.authentication.LoggedInUserId;
import drinkcounter.model.User;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 *
 * @author Toni
 */
@RestController
@RequestMapping("API/v2/profile")
public class ProfileApiController {

    private final DrinkLog drinkLog;
    private final OwnDrinks ownDrinks;
    private final UserAccounts userAccounts;
    private final Promilles promilles;

    public ProfileApiController(DrinkLog drinkLog, OwnDrinks ownDrinks, UserAccounts userAccounts, Promilles promilles) {
        this.drinkLog = drinkLog;
        this.ownDrinks = ownDrinks;
        this.userAccounts = userAccounts;
        this.promilles = promilles;
    }

    @GetMapping
    public UserDTO getUser(@LoggedInUser User user) {
        return OwnDrinksView.profile(promilles.of(user));
    }

    @PostMapping
    public void updateUser(@LoggedInUser User user,
                        @RequestParam("name") String name,
                        @RequestParam("email") String email,
                        @RequestParam("sex") User.Sex sex,
                        @RequestParam("weight") Float weight){
        user.setName(name);
        user.setEmail(email);
        user.setSex(sex);
        user.setWeight(weight); 
        userAccounts.update(user);
    }

    @PostMapping("drinks")
    public OwnDrinksDTO drink(@LoggedInUserId int userId,
            @RequestParam(value="volume", required=false) Float volume,
            @RequestParam(value="alcohol", required=false) Float alcoholPercentage,
            @RequestParam(value="timestamp", required=false) String timestamp){
        double alcoholAmount = AlcoholCalculator.STANDARD_DRINK_ALCOHOL_GRAMS;
        if (volume != null && alcoholPercentage != null) {
            alcoholAmount = AlcoholCalculator.getAlcoholAmount(volume, alcoholPercentage);
        }
        Date time = null;
        if(timestamp != null){
            time = Date.from(Instant.parse(timestamp));
        }
        return ownDrinks.add(userId, time, (float)alcoholAmount);
    }

    /** The user's drinks, oldest first. */
    @GetMapping("drinks")
    public List<DrinkDTO> getDrinks(@LoggedInUser User user){
        return drinkLog.drinksOf(user.getId()).stream().map(DrinkDTO::fromDrink).toList();
    }

    @PutMapping("drinks/{drinkId}")
    public OwnDrinksDTO changeDrink(@LoggedInUserId int userId, @PathVariable Integer drinkId,
            @RequestParam("volume") Float volume,
            @RequestParam("alcohol") Float alcoholPercentage){
        return ownDrinks.change(userId, drinkId, AlcoholCalculator.getAlcoholAmount(volume, alcoholPercentage));
    }

    @DeleteMapping("drinks/{drinkId}")
    public OwnDrinksDTO deleteDrink(@LoggedInUserId int userId, @PathVariable Integer drinkId){
        return ownDrinks.remove(userId, drinkId);
    }

    @ExceptionHandler(DateTimeParseException.class)
    public ResponseEntity<String> handleInvalidTimestamp(DateTimeParseException ex) {
        return ResponseEntity.badRequest().body("Invalid timestamp: " + ex.getMessage());
    }
}
